package photo

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base32"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"
	"unicode/utf8"
)

const (
	solveMethod = "POST"
	solvePath   = "/api/analyze/photo/question"
	judgeMethod = "POST"
	judgePath   = "/api/analyze/photo/answer"
)

var publicIDEncoding = base32.NewEncoding("0123456789ABCDEFGHJKMNPQRSTVWXYZ").WithPadding(base32.NoPadding)

func normalizeActorID(value string) (string, error) {
	value = strings.TrimSpace(value)
	if value == "" || len(value) > 128 {
		return "", ErrInvalidActorID
	}
	return value, nil
}

func normalizeSpaceID(value string) (string, error) {
	value = strings.TrimSpace(value)
	if !validPublicID(value) {
		return "", ErrInvalidSpaceID
	}
	return value, nil
}

func normalizeJudgeSessionID(value string) (string, error) {
	value = strings.TrimSpace(value)
	if !validPublicID(value) {
		return "", ErrInvalidJudgeSessionID
	}
	return value, nil
}

func normalizeIdempotencyKey(value string) (string, error) {
	value = strings.TrimSpace(value)
	if value == "" || len(value) > MaxIdempotencyKeyLength {
		return "", ErrInvalidIdempotencyKey
	}
	for index := 0; index < len(value); index++ {
		if value[index] < 0x21 || value[index] > 0x7e {
			return "", ErrInvalidIdempotencyKey
		}
	}
	return value, nil
}

func normalizeRequestID(value string) (string, error) {
	value = strings.TrimSpace(value)
	if value == "" || len(value) > 128 {
		return "", ErrInvalidRequestID
	}
	return value, nil
}

func validateImageInput(image []byte, mimeType, clientOCRText string) (string, string, error) {
	mimeType = strings.ToLower(strings.TrimSpace(mimeType))
	clientOCRText = strings.TrimSpace(clientOCRText)
	if len(image) > MaxImageBytes {
		return "", "", ErrInvalidImage
	}
	if len(image) > 0 {
		if !strings.HasPrefix(mimeType, "image/") || len(mimeType) > 64 {
			return "", "", ErrInvalidImage
		}
	} else if mimeType != "" {
		return "", "", ErrInvalidImage
	}
	if len([]byte(clientOCRText)) > MaxQuestionTextLength {
		return "", "", ErrInvalidImage
	}
	if len(image) == 0 && clientOCRText == "" {
		return "", "", ErrInvalidImage
	}
	return mimeType, clientOCRText, nil
}

func normalizeKnowledgeTags(tags []string) ([]string, error) {
	if len(tags) == 0 || len(tags) > MaxKnowledgeTags {
		return nil, ErrInvalidAIResult
	}
	result := make([]string, 0, len(tags))
	seen := make(map[string]struct{}, len(tags))
	for _, tag := range tags {
		tag = strings.TrimSpace(tag)
		if tag == "" || len([]byte(tag)) > 128 || !utf8.ValidString(tag) {
			return nil, ErrInvalidAIResult
		}
		if _, exists := seen[tag]; exists {
			continue
		}
		seen[tag] = struct{}{}
		result = append(result, tag)
	}
	if len(result) == 0 {
		return nil, ErrInvalidAIResult
	}
	return result, nil
}

func normalizeResultSource(value ResultSource) (ResultSource, error) {
	switch value {
	case ResultSourceServerAI, ResultSourceEdgeModel, ResultSourceRule:
		return value, nil
	default:
		return "", ErrInvalidAIResult
	}
}

func normalizeCorrection(
	source CorrectionSource,
	confidence *float64,
) (CorrectionSource, *float64, error) {
	if source == "" {
		source = CorrectionSourceNone
	}
	switch source {
	case CorrectionSourceNone:
		if confidence != nil {
			return "", nil, ErrInvalidAIResult
		}
		return source, nil, nil
	case CorrectionSourceEdgeModel, CorrectionSourceServerHarness:
		if confidence == nil || *confidence < 0 || *confidence > 1 {
			return "", nil, ErrInvalidAIResult
		}
		value := *confidence
		return source, &value, nil
	default:
		return "", nil, ErrInvalidAIResult
	}
}

func normalizeQuestionText(value string) (string, error) {
	value = strings.TrimSpace(value)
	if value == "" || len([]byte(value)) > MaxQuestionTextLength || !utf8.ValidString(value) {
		return "", ErrInvalidAIResult
	}
	return value, nil
}

func normalizeAnswerText(value string) (string, error) {
	value = strings.TrimSpace(value)
	if value == "" || len([]byte(value)) > MaxAnswerTextLength || !utf8.ValidString(value) {
		return "", ErrInvalidAIResult
	}
	return value, nil
}

func normalizeOptionalText(value string, maximum int) (string, error) {
	value = strings.TrimSpace(value)
	if len([]byte(value)) > maximum || !utf8.ValidString(value) {
		return "", ErrInvalidAIResult
	}
	return value, nil
}

func hashSolveInput(input SolveInput) string {
	return hashRequest(
		solveMethod,
		solvePath,
		strings.TrimSpace(input.RequestID),
		strings.ToLower(strings.TrimSpace(input.MimeType)),
		strings.TrimSpace(input.ClientOCRText),
		input.Image,
	)
}

func hashJudgeInput(input JudgeInput) string {
	return hashRequest(
		judgeMethod,
		judgePath,
		strings.TrimSpace(input.RequestID),
		strings.TrimSpace(input.JudgeSessionID),
		strings.ToLower(strings.TrimSpace(input.MimeType)),
		strings.TrimSpace(input.ClientOCRText),
		input.Image,
	)
}

func hashRequest(parts ...any) string {
	hash := sha256.New()
	for _, part := range parts {
		switch value := part.(type) {
		case string:
			_, _ = fmt.Fprintf(hash, "%d:", len(value))
			_, _ = hash.Write([]byte(value))
		case []byte:
			_, _ = fmt.Fprintf(hash, "%d:", len(value))
			_, _ = hash.Write(value)
		default:
			_, _ = fmt.Fprintf(hash, "%v", value)
		}
		_, _ = hash.Write([]byte{0})
	}
	return hex.EncodeToString(hash.Sum(nil))
}

func snapshotOf(value any) (json.RawMessage, error) {
	data, err := json.Marshal(value)
	if err != nil {
		return nil, err
	}
	return json.RawMessage(data), nil
}

func decodeSnapshot(snapshot json.RawMessage, target any) error {
	if len(snapshot) == 0 {
		return ErrIdempotencySnapshot
	}
	if err := json.Unmarshal(snapshot, target); err != nil {
		return errors.Join(ErrIdempotencySnapshot, err)
	}
	return nil
}

func validPublicID(value string) bool {
	if len(value) != 26 {
		return false
	}
	_, err := publicIDEncoding.DecodeString(value)
	return err == nil
}

func randomPublicID() (string, error) {
	var value [16]byte
	if _, err := rand.Read(value[:]); err != nil {
		return "", err
	}
	return publicIDEncoding.EncodeToString(value[:]), nil
}

func cloneProblem(item ProblemRecord) ProblemRecord {
	item.KnowledgeTags = append([]string(nil), item.KnowledgeTags...)
	if item.CorrectionConfidence != nil {
		value := *item.CorrectionConfidence
		item.CorrectionConfidence = &value
	}
	if item.IsCorrect != nil {
		value := *item.IsCorrect
		item.IsCorrect = &value
	}
	if item.Score != nil {
		value := *item.Score
		item.Score = &value
	}
	return item
}

func cloneSession(item JudgeSession) JudgeSession {
	return item
}

func cleanupContext(ctx context.Context) (context.Context, context.CancelFunc) {
	if ctx == nil {
		return context.WithTimeout(context.Background(), 5*time.Second)
	}
	return context.WithTimeout(context.WithoutCancel(ctx), 5*time.Second)
}
