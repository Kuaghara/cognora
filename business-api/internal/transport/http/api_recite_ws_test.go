package httptransport

import (
	"context"
	"encoding/base64"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"sync"
	"testing"
	"time"

	zhijianv1 "github.com/Kuaghara/complection/api/proto/gen/go/zhijian/v1"
	"github.com/Kuaghara/complection/business-api/internal/ai"
	"github.com/Kuaghara/complection/business-api/internal/recite"
	"github.com/Kuaghara/complection/business-api/internal/security"
	"github.com/Kuaghara/complection/business-api/internal/wsticket"
	"golang.org/x/net/websocket"
	"google.golang.org/protobuf/proto"
)

type fakeReciteInference struct {
	asrResponse *zhijianv1.TranscribeAsrResponse
	asrErr      error
	lastASR     ai.AsrRequest
}

func (f *fakeReciteInference) RecognizeOcr(
	context.Context,
	ai.OcrRequest,
) (*zhijianv1.RecognizeOcrResponse, error) {
	return &zhijianv1.RecognizeOcrResponse{}, nil
}

func (f *fakeReciteInference) TranscribeAsr(
	_ context.Context,
	request ai.AsrRequest,
) (*zhijianv1.TranscribeAsrResponse, error) {
	f.lastASR = request
	return f.asrResponse, f.asrErr
}

func (f *fakeReciteInference) PhotoSolve(
	context.Context,
	ai.PhotoSolveRequest,
) (*zhijianv1.PhotoSolveResult, error) {
	return &zhijianv1.PhotoSolveResult{}, nil
}

func (f *fakeReciteInference) PhotoJudge(
	context.Context,
	ai.PhotoJudgeRequest,
) (*zhijianv1.PhotoJudgeResult, error) {
	return &zhijianv1.PhotoJudgeResult{}, nil
}

func (f *fakeReciteInference) ReciteReview(
	context.Context,
	ai.ReciteReviewRequest,
) (*zhijianv1.ReciteReviewResult, error) {
	return &zhijianv1.ReciteReviewResult{}, nil
}

type fakeASRStreamSession struct {
	mu       sync.Mutex
	audio    []byte
	audioCh  chan struct{}
	finishCh chan struct{}
	recv     int
}

func newFakeASRStreamSession() *fakeASRStreamSession {
	return &fakeASRStreamSession{
		audioCh:  make(chan struct{}, 1),
		finishCh: make(chan struct{}),
	}
}

func (s *fakeASRStreamSession) SendAudio(audio []byte) error {
	s.mu.Lock()
	s.audio = append(s.audio, audio...)
	s.mu.Unlock()
	select {
	case s.audioCh <- struct{}{}:
	default:
	}
	return nil
}

func (s *fakeASRStreamSession) Finish() error {
	close(s.finishCh)
	return nil
}

func (s *fakeASRStreamSession) Recv() (ai.ASRStreamChunk, error) {
	s.recv++
	if s.recv == 1 {
		<-s.audioCh
		return ai.ASRStreamChunk{
			Sequence:   1,
			Text:       "先天下之忧",
			Confidence: 0.81,
		}, nil
	}
	<-s.finishCh
	return ai.ASRStreamChunk{
		Sequence:   2,
		Text:       "先天下之忧而忧",
		Confidence: 0.93,
		IsFinal:    true,
	}, nil
}

func (s *fakeASRStreamSession) Close() {}

type fakeReciteStreamingInference struct {
	*fakeReciteInference
	session *fakeASRStreamSession
	openErr error
}

func (f *fakeReciteStreamingInference) OpenASRStream(
	context.Context,
	ai.ASRStreamOpenRequest,
) (ai.ASRStreamSession, error) {
	if f.openErr != nil {
		return nil, f.openErr
	}
	return f.session, nil
}

func TestReciteWebSocketRequiresTicketAndResourceBinding(t *testing.T) {
	server := newReciteWSTestServer(t, &fakeWSTicketService{}, &fakeReciteInference{}, &fakeReciteRouteService{})
	defer server.Close()

	req, err := http.NewRequest(http.MethodGet, server.URL+"/api/analyze/recite/stream", nil)
	if err != nil {
		t.Fatalf("http.NewRequest() error = %v", err)
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatalf("Do() error = %v", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("missing-ticket status = %d, want 401", resp.StatusCode)
	}
	if _, err := websocket.Dial(reciteWSURL(server.URL), "", server.URL); err == nil {
		t.Fatal("expected websocket.Dial without ticket to fail before 101 upgrade")
	}
}

func TestReciteWebSocketRejectsInvalidTicket(t *testing.T) {
	tickets := &fakeWSTicketService{consumeErr: wsticket.ErrInvalidTicket}
	inference := &fakeReciteInference{}
	server := newReciteWSTestServer(t, tickets, inference, &fakeReciteRouteService{})
	defer server.Close()

	req, err := http.NewRequest(http.MethodGet, server.URL+"/api/analyze/recite/stream", nil)
	if err != nil {
		t.Fatalf("http.NewRequest() error = %v", err)
	}
	req.Header.Set("Authorization", "Bearer bad-ticket")
	req.Header.Set("X-WS-Resource-ID", "RECITE000000000000000000000")
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatalf("Do() error = %v", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("invalid-ticket status = %d, want 401", resp.StatusCode)
	}
	if audio := inference.lastASR.Audio; len(audio) != 0 {
		t.Fatalf("ASR was called for invalid ticket: %d bytes", len(audio))
	}
}

func TestReciteWebSocketStreamsAudioThroughASRAndTranscriptHandoff(t *testing.T) {
	const (
		ticket     = "opaque-ticket"
		resourceID = "RECITE000000000000000000000"
	)
	tickets := &fakeWSTicketService{consumeResult: wsticket.ConsumedTicket{
		UserPublicID:  "usr_owner",
		SpacePublicID: "space-1",
		Purpose:       wsticket.PurposeRecite,
		ResourceID:    resourceID,
		ExpiresAt:     time.Now().Add(time.Minute),
	}}
	confidence := 0.92
	inference := &fakeReciteInference{asrResponse: &zhijianv1.TranscribeAsrResponse{
		Text:       "先天下之忧而忧",
		Confidence: proto.Float64(confidence),
		Segments: []*zhijianv1.AsrSegment{
			{Text: "先天下之忧而忧", Confidence: proto.Float64(confidence)},
		},
	}}
	reciteService := &fakeReciteRouteService{}
	server := newReciteWSTestServer(t, tickets, inference, reciteService)
	defer server.Close()

	conn := dialReciteWS(t, server.URL, ticket, resourceID)
	defer conn.Close()

	var ready reciteWSMessage
	if err := websocket.JSON.Receive(conn, &ready); err != nil {
		t.Fatalf("receive ready: %v", err)
	}
	if ready.Type != "ready" || ready.ReciteSessionID != resourceID {
		t.Fatalf("ready response = %+v", ready)
	}
	for _, message := range []reciteWSMessage{
		{
			Type:         "start",
			MIMEType:     "audio/wav",
			Language:     "zh",
			SampleRateHz: proto.Int32(16000),
			Channels:     proto.Int32(1),
		},
		{Type: "audio", Data: base64.StdEncoding.EncodeToString([]byte("audio-bytes"))},
		{Type: "finish"},
	} {
		if err := websocket.JSON.Send(conn, message); err != nil {
			t.Fatalf("send %s: %v", message.Type, err)
		}
	}

	var finished reciteWSMessage
	if err := websocket.JSON.Receive(conn, &finished); err != nil {
		t.Fatalf("receive finished: %v", err)
	}
	if finished.Type != "finished" ||
		finished.Text != "先天下之忧而忧" ||
		finished.Confidence != confidence ||
		finished.ReciteSessionID != resourceID {
		t.Fatalf("finished response = %+v", finished)
	}
	if tickets.consumeCalls != 1 ||
		tickets.lastConsume.Ticket != ticket ||
		tickets.lastConsume.Purpose != wsticket.PurposeRecite ||
		tickets.lastConsume.ResourceID != resourceID {
		t.Fatalf("consume input = %+v, calls = %d", tickets.lastConsume, tickets.consumeCalls)
	}
	if string(inference.lastASR.Audio) != "audio-bytes" ||
		inference.lastASR.MIMEType != "audio/wav" ||
		inference.lastASR.Language != "zh" ||
		inference.lastASR.Lease == nil ||
		inference.lastASR.Lease.ExpiresAtUnix <= time.Now().Unix() {
		t.Fatalf("ASR request = %+v", inference.lastASR)
	}
	if reciteService.lastActor != "usr_owner" ||
		reciteService.lastSessionID != resourceID ||
		reciteService.lastTranscript.Text != "先天下之忧而忧" ||
		reciteService.lastTranscript.Confidence != confidence {
		t.Fatalf(
			"transcript handoff actor=%q session=%q result=%+v",
			reciteService.lastActor,
			reciteService.lastSessionID,
			reciteService.lastTranscript,
		)
	}
}

func TestReciteWebSocketRelaysASRPartialsAndFinalTranscript(t *testing.T) {
	const (
		ticket     = "opaque-ticket"
		resourceID = "RECITE000000000000000000000"
	)
	tickets := &fakeWSTicketService{consumeResult: wsticket.ConsumedTicket{
		UserPublicID:  "usr_owner",
		SpacePublicID: "space-1",
		Purpose:       wsticket.PurposeRecite,
		ResourceID:    resourceID,
		ExpiresAt:     time.Now().Add(time.Minute),
	}}
	session := newFakeASRStreamSession()
	inference := &fakeReciteStreamingInference{
		fakeReciteInference: &fakeReciteInference{},
		session:             session,
	}
	reciteService := &fakeReciteRouteService{}
	server := newReciteWSTestServer(t, tickets, inference, reciteService)
	defer server.Close()

	conn := dialReciteWS(t, server.URL, ticket, resourceID)
	defer conn.Close()

	var ready reciteWSMessage
	if err := websocket.JSON.Receive(conn, &ready); err != nil {
		t.Fatal(err)
	}
	for _, message := range []reciteWSMessage{
		{
			Type:         "start",
			MIMEType:     "audio/wav",
			Language:     "zh",
			SampleRateHz: proto.Int32(16000),
			Channels:     proto.Int32(1),
		},
		{Type: "audio", Data: base64.StdEncoding.EncodeToString([]byte("first-chunk"))},
		{Type: "audio", Data: base64.StdEncoding.EncodeToString([]byte("second-chunk"))},
		{Type: "finish"},
	} {
		if err := websocket.JSON.Send(conn, message); err != nil {
			t.Fatal(err)
		}
	}

	var partial reciteWSMessage
	if err := websocket.JSON.Receive(conn, &partial); err != nil {
		t.Fatal(err)
	}
	if partial.Type != "partial" || partial.Text != "先天下之忧" ||
		partial.ReciteSessionID != resourceID {
		t.Fatalf("partial = %+v", partial)
	}
	var finished reciteWSMessage
	if err := websocket.JSON.Receive(conn, &finished); err != nil {
		t.Fatal(err)
	}
	if finished.Type != "finished" || finished.Text != "先天下之忧而忧" ||
		finished.ReciteSessionID != resourceID {
		t.Fatalf("finished = %+v", finished)
	}
	session.mu.Lock()
	audio := string(session.audio)
	session.mu.Unlock()
	if audio != "first-chunksecond-chunk" {
		t.Fatalf("streamed audio = %q", audio)
	}
	if reciteService.lastTranscript.Text != "先天下之忧而忧" {
		t.Fatalf("persisted transcript = %+v", reciteService.lastTranscript)
	}
}

func TestReciteWebSocketFallsBackToUnaryASRWhenStreamOpenFails(t *testing.T) {
	const (
		ticket     = "opaque-ticket"
		resourceID = "RECITE000000000000000000000"
	)
	tickets := &fakeWSTicketService{consumeResult: wsticket.ConsumedTicket{
		UserPublicID:  "usr_owner",
		SpacePublicID: "space-1",
		Purpose:       wsticket.PurposeRecite,
		ResourceID:    resourceID,
		ExpiresAt:     time.Now().Add(time.Minute),
	}}
	inference := &fakeReciteStreamingInference{
		fakeReciteInference: &fakeReciteInference{asrResponse: &zhijianv1.TranscribeAsrResponse{
			Text:       "回退识别结果",
			Confidence: proto.Float64(0.88),
		}},
		openErr: context.DeadlineExceeded,
	}
	reciteService := &fakeReciteRouteService{}
	server := newReciteWSTestServer(t, tickets, inference, reciteService)
	defer server.Close()

	conn := dialReciteWS(t, server.URL, ticket, resourceID)
	defer conn.Close()

	var ready reciteWSMessage
	if err := websocket.JSON.Receive(conn, &ready); err != nil {
		t.Fatal(err)
	}
	for _, message := range []reciteWSMessage{
		{Type: "start", MIMEType: "audio/wav", Language: "zh"},
		{Type: "audio", Data: base64.StdEncoding.EncodeToString([]byte("fallback-audio"))},
		{Type: "finish"},
	} {
		if err := websocket.JSON.Send(conn, message); err != nil {
			t.Fatal(err)
		}
	}

	var finished reciteWSMessage
	if err := websocket.JSON.Receive(conn, &finished); err != nil {
		t.Fatal(err)
	}
	if finished.Type != "finished" || finished.Text != "回退识别结果" ||
		finished.ReciteSessionID != resourceID {
		t.Fatalf("fallback finished = %+v", finished)
	}
	if string(inference.lastASR.Audio) != "fallback-audio" {
		t.Fatalf("fallback audio = %q", inference.lastASR.Audio)
	}
	if reciteService.lastTranscript.Text != "回退识别结果" {
		t.Fatalf("persisted transcript = %+v", reciteService.lastTranscript)
	}
}

func TestReciteWebSocketReportsTranscriptRejection(t *testing.T) {
	tickets := &fakeWSTicketService{consumeResult: wsticket.ConsumedTicket{
		UserPublicID:  "usr_owner",
		SpacePublicID: "space-1",
		ResourceID:    "RECITE000000000000000000000",
	}}
	inference := &fakeReciteInference{asrResponse: &zhijianv1.TranscribeAsrResponse{
		Text:       "识别结果",
		Confidence: proto.Float64(0.8),
	}}
	reciteService := &fakeReciteRouteService{finishErr: recite.ErrSessionNotFound}
	server := newReciteWSTestServer(t, tickets, inference, reciteService)
	defer server.Close()

	conn := dialReciteWS(
		t,
		server.URL,
		"opaque-ticket",
		"RECITE000000000000000000000",
	)
	defer conn.Close()

	var ready reciteWSMessage
	if err := websocket.JSON.Receive(conn, &ready); err != nil {
		t.Fatalf("receive ready: %v", err)
	}
	if err := websocket.JSON.Send(conn, reciteWSMessage{
		Type: "audio",
		Data: base64.StdEncoding.EncodeToString([]byte("audio-bytes")),
	}); err != nil {
		t.Fatalf("send audio: %v", err)
	}
	if err := websocket.JSON.Send(conn, reciteWSMessage{Type: "finish"}); err != nil {
		t.Fatalf("send finish: %v", err)
	}

	var response reciteWSMessage
	if err := websocket.JSON.Receive(conn, &response); err != nil {
		t.Fatalf("receive transcript rejection: %v", err)
	}
	if response.Type != "error" || response.ErrorCode != "TRANSCRIPT_REJECTED" {
		t.Fatalf("transcript rejection = %+v", response)
	}
}

func newReciteWSTestServer(
	t *testing.T,
	tickets WSTicketService,
	inference ai.Inference,
	reciteService recite.Service,
) *httptest.Server {
	t.Helper()
	dependencies := apiTestDependencies(
		&fakeAuthService{},
		&fakeSpaceService{},
		&fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_owner"}},
	)
	dependencies.Tickets = tickets
	dependencies.Inference = inference
	dependencies.Recite = reciteService
	return httptest.NewServer(apiNewTestRouterWithDependencies(t, dependencies))
}

func dialReciteWS(t *testing.T, serverURL, ticket, resourceID string) *websocket.Conn {
	t.Helper()
	header := http.Header{}
	header.Set("Authorization", "Bearer "+ticket)
	header.Set("X-WS-Resource-ID", resourceID)
	location, err := url.Parse(reciteWSURL(serverURL))
	if err != nil {
		t.Fatalf("parse websocket URL: %v", err)
	}
	origin, err := url.Parse(serverURL)
	if err != nil {
		t.Fatalf("parse websocket origin: %v", err)
	}
	conn, err := websocket.DialConfig(&websocket.Config{
		Location: location,
		Origin:   origin,
		Header:   header,
		Version:  websocket.ProtocolVersionHybi13,
	})
	if err != nil {
		t.Fatalf("websocket.DialConfig() error = %v", err)
	}
	return conn
}

func reciteWSURL(serverURL string) string {
	return "ws" + strings.TrimPrefix(serverURL, "http") + "/api/analyze/recite/stream"
}

var _ ai.Inference = (*fakeReciteInference)(nil)

func TestReciteWebSocketUsesConfiguredHeartbeatAndClosesOnMissedPong(t *testing.T) {
	tickets := &fakeWSTicketService{consumeResult: wsticket.ConsumedTicket{
		UserPublicID:  "usr_owner",
		SpacePublicID: "space-1",
		ResourceID:    "RECITE000000000000000000000",
	}}
	dependencies := apiTestDependencies(
		&fakeAuthService{},
		&fakeSpaceService{},
		&fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_owner"}},
	)
	dependencies.Tickets = tickets
	dependencies.Inference = &fakeReciteInference{}
	dependencies.Recite = &fakeReciteRouteService{}
	dependencies.WebSocketPingInterval = 10 * time.Millisecond
	dependencies.WebSocketPongTimeout = 35 * time.Millisecond
	server := httptest.NewServer(apiNewTestRouterWithDependencies(t, dependencies))
	defer server.Close()

	conn := dialReciteWS(t, server.URL, "opaque-ticket", "RECITE000000000000000000000")
	defer conn.Close()
	var ready reciteWSMessage
	if err := websocket.JSON.Receive(conn, &ready); err != nil {
		t.Fatalf("receive ready: %v", err)
	}

	_ = conn.SetDeadline(time.Now().Add(time.Second))
	sawPing := false
	for {
		var message reciteWSMessage
		err := websocket.JSON.Receive(conn, &message)
		if err != nil {
			break
		}
		if message.Type == "ping" {
			sawPing = true
		}
	}
	if !sawPing {
		t.Fatal("configured heartbeat ping was not observed")
	}
}
