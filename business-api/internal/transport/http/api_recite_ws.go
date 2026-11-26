package httptransport

import (
	"context"
	"encoding/base64"
	"io"
	"net/http"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	zhijianv1 "github.com/Kuaghara/complection/api/proto/gen/go/zhijian/v1"
	"github.com/Kuaghara/complection/business-api/internal/ai"
	"github.com/Kuaghara/complection/business-api/internal/recite"
	"github.com/Kuaghara/complection/business-api/internal/util"
	"github.com/Kuaghara/complection/business-api/internal/wsticket"
	"golang.org/x/net/websocket"
)

const (
	reciteWSMaxAudioBytes = 25 << 20
	reciteWSMaxTextBytes  = 1 << 20
)

type reciteWSMessage struct {
	Type            string  `json:"type"`
	Data            string  `json:"data,omitempty"`
	MIMEType        string  `json:"mimeType,omitempty"`
	SampleRateHz    *int32  `json:"sampleRateHz,omitempty"`
	Channels        *int32  `json:"channels,omitempty"`
	Language        string  `json:"language,omitempty"`
	Text            string  `json:"text,omitempty"`
	Confidence      float64 `json:"confidence,omitempty"`
	ReciteSessionID string  `json:"reciteSessionId,omitempty"`
	ErrorCode       string  `json:"errorCode,omitempty"`
	Message         string  `json:"message,omitempty"`
}

type reciteWSTicketContextKey struct{}

func (a *API) mountReciteWebSocket(mux *http.ServeMux) {
	if a.tickets == nil || a.inference == nil || a.recite == nil {
		return
	}
	wsServer := websocket.Server{
		Handler: websocket.Handler(a.handleReciteWebSocket),
		Handshake: func(_ *websocket.Config, _ *http.Request) error {
			return nil
		},
	}
	mux.HandleFunc("/api/analyze/recite/stream", func(w http.ResponseWriter, r *http.Request) {
		ticket := bearerValue(r.Header.Get("Authorization"))
		resourceID := strings.TrimSpace(r.Header.Get("X-WS-Resource-ID"))
		if ticket == "" || resourceID == "" {
			apiWriteProblem(
				w,
				r,
				http.StatusUnauthorized,
				apiCodeWSTicketInvalid,
				"websocket ticket and resource binding are required",
			)
			return
		}
		consumed, err := a.tickets.Consume(r.Context(), wsticket.ConsumeInput{
			Ticket:     ticket,
			Purpose:    wsticket.PurposeRecite,
			ResourceID: resourceID,
		})
		if err != nil {
			apiWriteProblem(
				w,
				r,
				http.StatusUnauthorized,
				apiCodeWSTicketInvalid,
				"websocket ticket is invalid, expired, used, or does not match",
			)
			return
		}
		ctx := context.WithValue(r.Context(), reciteWSTicketContextKey{}, consumed)
		wsServer.ServeHTTP(w, r.WithContext(ctx))
	})
}

func (a *API) handleReciteWebSocket(conn *websocket.Conn) {
	defer func() { _ = conn.Close() }()
	conn.MaxPayloadBytes = 36 << 20
	request := conn.Request()
	consumed, ok := request.Context().Value(reciteWSTicketContextKey{}).(wsticket.ConsumedTicket)
	if !ok {
		_ = websocket.JSON.Send(conn, reciteWSMessage{
			Type:      "error",
			ErrorCode: "WS_TICKET_INVALID",
			Message:   "websocket ticket is missing from handshake context",
		})
		return
	}
	resourceID := consumed.ResourceID
	wsRequestID := apiServiceRequestID(request)
	lease, err := ai.NewRunLease(
		consumed.UserPublicID,
		consumed.SpacePublicID,
		consumed.ResourceID,
		nil,
		a.runLeaseTTL,
	)
	if err != nil {
		_ = websocket.JSON.Send(conn, reciteWSMessage{
			Type:      "error",
			ErrorCode: "WS_LEASE_FAILED",
			Message:   "websocket lease could not be created",
		})
		return
	}
	_ = websocket.JSON.Send(conn, reciteWSMessage{
		Type:            "ready",
		ReciteSessionID: resourceID,
	})

	audio := make([]byte, 0, 256<<10)
	mimeType := "audio/wav"
	language := "auto"
	var sampleRate, channels *int32
	streamingInference, canStream := a.inference.(ai.ASRStreamingInference)
	var (
		asrStream         ai.ASRStreamSession
		finalCh           chan ai.ASRStreamChunk
		streamErr         chan error
		sendMu            sync.Mutex
		streamUnavailable bool
	)
	defer func() {
		if asrStream != nil {
			asrStream.Close()
		}
	}()
	send := func(message reciteWSMessage) error {
		sendMu.Lock()
		defer sendMu.Unlock()
		return websocket.JSON.Send(conn, message)
	}

	var lastPongAt atomic.Int64
	lastPongAt.Store(time.Now().UnixNano())
	heartbeatDone := make(chan struct{})
	defer close(heartbeatDone)
	pingInterval := positiveDurationOr(a.websocketPingInterval, 25*time.Second)
	pongTimeout := positiveDurationOr(a.websocketPongTimeout, 45*time.Second)
	go func() {
		ticker := time.NewTicker(pingInterval)
		defer ticker.Stop()
		for {
			select {
			case <-heartbeatDone:
				return
			case now := <-ticker.C:
				lastPong := time.Unix(0, lastPongAt.Load())
				if now.Sub(lastPong) > pongTimeout {
					_ = conn.Close()
					return
				}
				if err := send(reciteWSMessage{Type: "ping"}); err != nil {
					return
				}
			}
		}
	}()
	ensureStream := func() bool {
		if asrStream != nil {
			return true
		}
		if !canStream || streamUnavailable {
			return false
		}
		session, err := streamingInference.OpenASRStream(
			request.Context(),
			ai.ASRStreamOpenRequest{
				RequestID:  wsRequestID,
				MIMEType:   mimeType,
				Language:   language,
				SampleRate: sampleRate,
				Channels:   channels,
				Lease:      lease,
			},
		)
		if err != nil {
			streamUnavailable = true
			return false
		}
		asrStream = session
		finalCh = make(chan ai.ASRStreamChunk, 1)
		streamErr = make(chan error, 1)
		go func() {
			for {
				chunk, recvErr := session.Recv()
				if recvErr != nil {
					if recvErr == io.EOF {
						streamErr <- io.ErrUnexpectedEOF
					} else {
						streamErr <- recvErr
					}
					return
				}
				if chunk.IsFinal {
					finalCh <- chunk
					return
				}
				_ = send(reciteWSMessage{
					Type:            "partial",
					Text:            chunk.Text,
					Confidence:      chunk.Confidence,
					ReciteSessionID: resourceID,
				})
			}
		}()
		return true
	}
	for {
		var message reciteWSMessage
		if err := websocket.JSON.Receive(conn, &message); err != nil {
			return
		}
		switch strings.ToLower(strings.TrimSpace(message.Type)) {
		case "start":
			if value := strings.TrimSpace(message.MIMEType); value != "" {
				mimeType = value
			}
			if value := strings.TrimSpace(message.Language); value != "" {
				language = value
			}
			sampleRate = message.SampleRateHz
			channels = message.Channels
			ensureStream()
		case "audio":
			chunk, decodeErr := base64.StdEncoding.DecodeString(message.Data)
			if decodeErr != nil || len(chunk) == 0 {
				_ = send(reciteWSMessage{
					Type:      "error",
					ErrorCode: "AUDIO_CHUNK_INVALID",
					Message:   "audio chunk is not valid base64",
				})
				return
			}
			if len(audio)+len(chunk) > reciteWSMaxAudioBytes {
				_ = send(reciteWSMessage{
					Type:      "error",
					ErrorCode: "AUDIO_TOO_LARGE",
					Message:   "audio stream exceeds the size limit",
				})
				return
			}
			audio = append(audio, chunk...)
			if !ensureStream() {
				continue
			}
			if err := asrStream.SendAudio(chunk); err != nil {
				asrStream.Close()
				asrStream = nil
				streamUnavailable = true
			}
		case "pong":
			lastPongAt.Store(time.Now().UnixNano())
		case "finish":
			if len(audio) == 0 {
				_ = send(reciteWSMessage{
					Type:      "error",
					ErrorCode: "AUDIO_REQUIRED",
					Message:   "at least one audio chunk is required",
				})
				return
			}
			if asrStream != nil {
				final, ok := finishASRStream(request.Context(), asrStream, finalCh, streamErr)
				if ok && strings.TrimSpace(final.Text) != "" {
					asr := recite.ASRResult{
						Text:       final.Text,
						Confidence: final.Confidence,
					}
					if err := a.recite.SubmitTranscript(
						request.Context(),
						consumed.UserPublicID,
						consumed.ResourceID,
						asr,
					); err != nil {
						_ = send(reciteWSMessage{
							Type:      "error",
							ErrorCode: "TRANSCRIPT_REJECTED",
							Message:   "transcript does not match an active recite session",
						})
						return
					}
					_ = send(reciteWSMessage{
						Type:            "finished",
						Text:            asr.Text,
						Confidence:      asr.Confidence,
						ReciteSessionID: resourceID,
					})
					return
				}
				asrStream.Close()
				asrStream = nil
				streamUnavailable = true
			}
			a.finishReciteWebSocket(
				request.Context(),
				send,
				consumed,
				lease,
				audio,
				mimeType,
				language,
				sampleRate,
				channels,
			)
			return
		default:
			if len(message.Text) > reciteWSMaxTextBytes {
				return
			}
		}
	}
}

func finishASRStream(
	ctx context.Context,
	stream ai.ASRStreamSession,
	finalCh <-chan ai.ASRStreamChunk,
	streamErr <-chan error,
) (ai.ASRStreamChunk, bool) {
	if err := stream.Finish(); err != nil {
		return ai.ASRStreamChunk{}, false
	}
	select {
	case final := <-finalCh:
		return final, true
	case <-streamErr:
		return ai.ASRStreamChunk{}, false
	case <-ctx.Done():
		return ai.ASRStreamChunk{}, false
	}
}

func (a *API) finishReciteWebSocket(
	ctx context.Context,
	send func(reciteWSMessage) error,
	consumed wsticket.ConsumedTicket,
	lease *zhijianv1.RunLease,
	audio []byte,
	mimeType, language string,
	sampleRate, channels *int32,
) {
	response, err := a.inference.TranscribeAsr(ctx, ai.AsrRequest{
		RequestID:  util.NewRequestID(),
		Audio:      append([]byte(nil), audio...),
		MIMEType:   mimeType,
		Language:   language,
		SampleRate: sampleRate,
		Channels:   channels,
		Lease:      lease,
	})
	if err != nil {
		_ = send(reciteWSMessage{
			Type:      "error",
			ErrorCode: "ASR_FAILED",
			Message:   "audio transcription failed",
		})
		return
	}
	lowConfidence := make([]string, 0)
	for _, segment := range response.GetSegments() {
		if segment.GetConfidence() > 0 && segment.GetConfidence() < 0.75 {
			if text := strings.TrimSpace(segment.GetText()); text != "" {
				lowConfidence = append(lowConfidence, text)
			}
		}
	}
	asr := recite.ASRResult{
		Text:               response.GetText(),
		Confidence:         response.GetConfidence(),
		LowConfidenceWords: lowConfidence,
	}
	if err := a.recite.SubmitTranscript(
		ctx,
		consumed.UserPublicID,
		consumed.ResourceID,
		asr,
	); err != nil {
		_ = send(reciteWSMessage{
			Type:      "error",
			ErrorCode: "TRANSCRIPT_REJECTED",
			Message:   "transcript does not match an active recite session",
		})
		return
	}
	_ = send(reciteWSMessage{
		Type:            "finished",
		Text:            asr.Text,
		Confidence:      asr.Confidence,
		ReciteSessionID: consumed.ResourceID,
	})
}

func bearerValue(header string) string {
	parts := strings.Fields(header)
	if len(parts) == 2 && strings.EqualFold(parts[0], "Bearer") {
		return parts[1]
	}
	return ""
}
