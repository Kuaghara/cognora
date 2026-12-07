package photo

import (
	"context"
	"strings"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
)

// RecognizeOCR 执行无持久化单张图片 OCR 识别（5 MB 上限，原始字节仅在内存流转）。
func (s *Service) RecognizeOCR(ctx context.Context, in OCRInput) (OCRResult, error) {
	actor, err := requireActor(in.ActorID)
	if err != nil {
		return OCRResult{}, err
	}
	mime, err := validateOCRMedia(in.Image, in.MimeType)
	if err != nil {
		return OCRResult{}, err
	}
	spaceID, err := s.spaces.ResolveActiveSpace(ctx, actor)
	if err != nil {
		return OCRResult{}, err
	}
	if strings.TrimSpace(spaceID) == "" {
		return OCRResult{}, ErrNoActiveSpace
	}

	reqID := normalizeReqID(ctx, in.RequestID)
	callCtx := ai.WithCallAuth(ctx, ai.CallAuth{UserID: actor, SpaceID: spaceID})
	resp, err := s.ai.RecognizeOCR(callCtx, ai.OCRReq{
		RequestID:  reqID,
		ImageBytes: in.Image,
		MimeType:   mime,
	})
	if err != nil {
		return OCRResult{}, err
	}
	return OCRResult{
		Text:          resp.Text,
		Engine:        resp.Engine,
		Model:         resp.Model,
		Confidence:    resp.Confidence,
		MinConfidence: resp.MinConfidence,
		InferenceMs:   resp.InferenceMs,
	}, nil
}

func validateOCRMedia(img []byte, mime string) (string, error) {
	if len(img) == 0 {
		return "", ErrInvalidInput.WithMessage("请上传待识别图片")
	}
	if len(img) > MaxImageBytes {
		return "", ErrImageTooLarge
	}
	raw := strings.TrimSpace(mime)
	if raw == "" {
		return "image/jpeg", nil
	}
	norm, ok := normalizeMime(raw)
	if !ok {
		return "", ErrInvalidInput.WithMessage("仅支持 JPEG / PNG / WebP 图片格式")
	}
	return norm, nil
}
