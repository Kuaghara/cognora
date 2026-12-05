package ai

import (
	"context"
	"errors"
	"io"

	cognorav1 "github.com/Kuaghara/cognora/api/proto/gen/go/cognora/v1"
)

// RecognizeOCR 调用单次图片 OCR 识别。
func (c *Client) RecognizeOCR(ctx context.Context, req OCRReq) (OCRResp, error) {
	resp, err := c.inference.RecognizeOcr(ctx, &cognorav1.RecognizeOcrRequest{
		RequestId:  req.RequestID,
		ImageBytes: req.ImageBytes,
		MimeType:   req.MimeType,
	})
	if err != nil {
		return OCRResp{}, mapRPCError(err)
	}
	return OCRResp{
		RequestID:     resp.GetRequestId(),
		Engine:        resp.GetEngine(),
		Model:         resp.GetModel(),
		Text:          resp.GetText(),
		Confidence:    resp.GetConfidence(),
		MinConfidence: resp.GetMinConfidence(),
		InferenceMs:   resp.GetInferenceMs(),
	}, nil
}

// TranscribeASR 调用单次音频 ASR 转写。
func (c *Client) TranscribeASR(ctx context.Context, req ASRReq) (ASRResp, error) {
	resp, err := c.inference.TranscribeAsr(ctx, &cognorav1.TranscribeAsrRequest{
		RequestId:    req.RequestID,
		AudioBytes:   req.AudioBytes,
		MimeType:     req.MimeType,
		Language:     req.Language,
		SampleRateHz: req.SampleRateHz,
		Channels:     req.Channels,
	})
	if err != nil {
		return ASRResp{}, mapRPCError(err)
	}
	return ASRResp{
		RequestID:   resp.GetRequestId(),
		Engine:      resp.GetEngine(),
		Language:    resp.GetLanguage(),
		Text:        resp.GetText(),
		InferenceMs: resp.GetInferenceMs(),
	}, nil
}

// OpenASRStream 打开双向流式 ASR 连接，调用方结束发送时必须调用 Finish 或 Close。
func (c *Client) OpenASRStream(ctx context.Context) (ASRStreamClient, error) {
	streamCtx, cancel := context.WithCancel(ctx)
	stream, err := c.inference.TranscribeAsrStream(streamCtx)
	if err != nil {
		cancel()
		return nil, mapRPCError(err)
	}
	return &asrStream{stream: stream, cancel: cancel}, nil
}

type asrStream struct {
	stream     cognorav1.InferenceService_TranscribeAsrStreamClient
	cancel     context.CancelFunc
	sendClosed bool
}

func (s *asrStream) SendStart(start ASRStart) error {
	err := s.stream.Send(&cognorav1.TranscribeAsrStreamRequest{
		RequestId: start.RequestID,
		Payload: &cognorav1.TranscribeAsrStreamRequest_Start{
			Start: &cognorav1.AsrStreamStart{
				MimeType:     start.MimeType,
				Language:     start.Language,
				SampleRateHz: start.SampleRateHz,
				Channels:     start.Channels,
			},
		},
	})
	return mapRPCError(err)
}

func (s *asrStream) SendChunk(reqID string, chunk []byte) error {
	err := s.stream.Send(&cognorav1.TranscribeAsrStreamRequest{
		RequestId: reqID,
		Payload:   &cognorav1.TranscribeAsrStreamRequest_AudioChunk{AudioChunk: chunk},
	})
	return mapRPCError(err)
}

func (s *asrStream) Finish(reqID string) error {
	if s.sendClosed {
		return nil
	}
	if err := s.stream.Send(&cognorav1.TranscribeAsrStreamRequest{
		RequestId: reqID,
		Payload:   &cognorav1.TranscribeAsrStreamRequest_Finish{Finish: true},
	}); err != nil {
		return mapRPCError(err)
	}
	s.sendClosed = true
	return mapRPCError(s.stream.CloseSend())
}

func (s *asrStream) Recv() (ASRChunk, error) {
	resp, err := s.stream.Recv()
	if errors.Is(err, io.EOF) {
		return ASRChunk{}, io.EOF
	}
	if err != nil {
		return ASRChunk{}, mapRPCError(err)
	}
	res := resp.GetResult()
	return ASRChunk{
		Sequence:   res.GetSequence(),
		Text:       res.GetText(),
		Confidence: res.Confidence,
		StartMs:    res.GetStartMs(),
		EndMs:      res.GetEndMs(),
		IsFinal:    res.GetIsFinal(),
	}, nil
}

func (s *asrStream) Close() error {
	var err error
	if !s.sendClosed {
		s.sendClosed = true
		err = s.stream.CloseSend()
	}
	s.cancel()
	return mapRPCError(err)
}

// PhotoSolve 调用拍照解题流式 RPC（内部严格 defer cancel() 防流泄漏）。
func (c *Client) PhotoSolve(
	ctx context.Context,
	req PhotoSolveReq,
	onEvent func(FeatureEvent) error,
) error {
	streamCtx, cancel := context.WithCancel(ctx)
	defer cancel()

	stream, err := c.inference.PhotoSolve(streamCtx, &cognorav1.PhotoSolveRequest{
		RequestId:       req.RequestID,
		ProblemRecordId: req.ProblemRecordID,
		ImageBytes:      req.ImageBytes,
		MimeType:        req.MimeType,
		ClientOcrText:   req.ClientOCRText,
		JudgeSessionId:  req.JudgeSessionID,
	})
	if err != nil {
		return mapRPCError(err)
	}
	return consumeFeatureStream(stream, onEvent)
}

// PhotoJudge 调用第二步判题流式 RPC，透传 Go Redis 中的参考解字段。
func (c *Client) PhotoJudge(
	ctx context.Context,
	req PhotoJudgeReq,
	onEvent func(FeatureEvent) error,
) error {
	streamCtx, cancel := context.WithCancel(ctx)
	defer cancel()

	stream, err := c.inference.PhotoJudge(streamCtx, &cognorav1.PhotoJudgeRequest{
		RequestId:              req.RequestID,
		ProblemRecordId:        req.ProblemRecordID,
		JudgeSessionId:         req.JudgeSessionID,
		ImageBytes:             req.ImageBytes,
		MimeType:               req.MimeType,
		ClientOcrText:          req.ClientOCRText,
		QuestionText:           req.QuestionText,
		ReferenceAnswer:        req.ReferenceAnswer,
		ReferenceAnalysis:      req.ReferenceAnalysis,
		ReferenceKnowledgeTags: req.ReferenceKnowledgeTags,
	})
	if err != nil {
		return mapRPCError(err)
	}
	return consumeFeatureStream(stream, onEvent)
}

// ReciteReview 调用背诵语义复核流式 RPC。
func (c *Client) ReciteReview(
	ctx context.Context,
	req ReciteReviewReq,
	onEvent func(FeatureEvent) error,
) error {
	streamCtx, cancel := context.WithCancel(ctx)
	defer cancel()

	stream, err := c.inference.ReciteReview(streamCtx, &cognorav1.ReciteReviewRequest{
		RequestId:          req.RequestID,
		ReciteRecordId:     req.ReciteRecordID,
		TargetText:         req.TargetText,
		AsrText:            req.ASRText,
		AsrConfidence:      req.ASRConfidence,
		DeterministicScore: req.DeterministicScore,
		ComparisonJson:     req.ComparisonJSON,
	})
	if err != nil {
		return mapRPCError(err)
	}
	return consumeFeatureStream(stream, onEvent)
}

type featureReceiver interface {
	Recv() (*cognorav1.FeatureEvent, error)
}

func consumeFeatureStream(stream featureReceiver, onEvent func(FeatureEvent) error) error {
	for {
		ev, err := stream.Recv()
		if errors.Is(err, io.EOF) {
			return nil
		}
		if err != nil {
			return mapRPCError(err)
		}
		if onEvent != nil {
			if cbErr := onEvent(FeatureEvent{
				Event:        ev.GetEvent(),
				RequestID:    ev.GetRequestId(),
				Seq:          ev.GetSeq(),
				Stage:        ev.GetStage(),
				Field:        ev.GetField(),
				Delta:        ev.GetDelta(),
				ResultJSON:   ev.GetResultJson(),
				ErrorCode:    ev.GetErrorCode(),
				ErrorMessage: ev.GetErrorMessage(),
			}); cbErr != nil {
				return cbErr
			}
		}
	}
}
