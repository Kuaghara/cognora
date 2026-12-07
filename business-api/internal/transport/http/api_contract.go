package httptransport

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"strings"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/approval"
	"github.com/Kuaghara/complection/business-api/internal/auth"
	"github.com/Kuaghara/complection/business-api/internal/plan"
	"github.com/Kuaghara/complection/business-api/internal/space"
	"github.com/Kuaghara/complection/business-api/internal/util"
	"google.golang.org/grpc/codes"
	grpcstatus "google.golang.org/grpc/status"
)

const (
	apiCodeOK                   = 0
	apiCodeInvalid              = 4000
	apiCodeUnauthenticated      = 4010
	apiCodeRefreshReplay        = 4011
	apiCodeForbidden            = 4030
	apiCodeNotFound             = 4040
	apiCodeNoActiveSpace        = 4091
	apiCodeIdempotencyConflict  = 4092
	apiCodeOperationRunning     = 4093
	apiCodeRunStateRejected     = 4095
	apiCodeLeaseRejected        = 4096
	apiCodeWrongBookIDExhausted = 4098
	apiCodeSchemaInvalid        = 4220
	apiCodeInternal             = 5000
	apiCodeAIServiceFailed      = 5020
	apiCodeAIServiceTimeout     = 5021
	apiCodeAIServiceUnavailable = 5023

	apiMaxJSONBodyBytes = 1 << 20
)

var (
	errInvalidRequest      = errors.New("invalid request")
	errUnauthenticated     = errors.New("unauthenticated")
	errForbidden           = errors.New("forbidden")
	errIdempotencyConflict = errors.New("idempotency conflict")
	errOperationInProgress = errors.New("operation in progress")
)

type apiEnvelope struct {
	Code      int    `json:"code"`
	Message   string `json:"message"`
	Data      any    `json:"data"`
	RequestID string `json:"requestId"`
	Timestamp string `json:"timestamp"`
}

type apiProblem struct {
	status  int
	code    int
	message string
}

func apiWriteSuccess(w http.ResponseWriter, r *http.Request, data any) {
	apiWriteEnvelope(w, r, http.StatusOK, apiCodeOK, "OK", data)
}

func apiWriteError(w http.ResponseWriter, r *http.Request, err error) {
	problem := apiClassifyError(err)
	apiWriteEnvelope(w, r, problem.status, problem.code, problem.message, nil)
}

func apiWriteProblem(w http.ResponseWriter, r *http.Request, status, code int, message string) {
	apiWriteEnvelope(w, r, status, code, message, nil)
}

func apiWriteEnvelope(w http.ResponseWriter, r *http.Request, status, code int, message string, data any) {
	requestID, _ := util.RequestIDFromContext(r.Context())
	if requestID == "" {
		requestID = util.NormalizeRequestID(r.Header.Get(util.RequestIDHeader))
	}
	if requestID == "" {
		requestID = util.NewRequestID()
	}
	w.Header().Set(util.RequestIDHeader, requestID)
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(apiEnvelope{
		Code:      code,
		Message:   message,
		Data:      data,
		RequestID: requestID,
		Timestamp: time.Now().UTC().Format(time.RFC3339Nano),
	})
}

func apiClassifyError(err error) apiProblem {
	switch {
	case err == nil:
		return apiProblem{status: http.StatusInternalServerError, code: apiCodeInternal, message: "internal server error"}
	case errors.Is(err, errInvalidRequest),
		errors.Is(err, auth.ErrInvalidInput),
		errors.Is(err, auth.ErrUsernameConflict),
		errors.Is(err, auth.ErrCurrentPasswordIncorrect),
		errors.Is(err, space.ErrInvalidSpaceID),
		errors.Is(err, space.ErrInvalidSpaceInput),
		errors.Is(err, space.ErrInvalidTemplate),
		errors.Is(err, space.ErrInvalidAssistantPersona),
		errors.Is(err, space.ErrInvalidFeatureCode),
		errors.Is(err, space.ErrInvalidFeaturePayload),
		errors.Is(err, space.ErrTooManyFeatures),
		errors.Is(err, space.ErrFeatureLimitExceeded),
		errors.Is(err, plan.ErrInvalidPlanID),
		errors.Is(err, plan.ErrInvalidWeekStart),
		errors.Is(err, plan.ErrInvalidInput),
		errors.Is(err, plan.ErrInvalidStatus),
		errors.Is(err, plan.ErrInvalidSource),
		errors.Is(err, plan.ErrInvalidTask),
		errors.Is(err, plan.ErrDateRangeTooLong),
		errors.Is(err, plan.ErrTooManyTasks),
		errors.Is(err, approval.ErrInvalidInput),
		errors.Is(err, approval.ErrUnsupportedTool):
		return apiProblem{status: http.StatusBadRequest, code: apiCodeInvalid, message: "invalid request or business rule violation"}
	case errors.Is(err, errUnauthenticated),
		errors.Is(err, auth.ErrInvalidCredentials),
		errors.Is(err, auth.ErrInvalidRefreshToken),
		errors.Is(err, auth.ErrUserNotFound),
		errors.Is(err, space.ErrInvalidActorID),
		errors.Is(err, plan.ErrInvalidActorID):
		return apiProblem{status: http.StatusUnauthorized, code: apiCodeUnauthenticated, message: "authentication required or credentials invalid"}
	case errors.Is(err, auth.ErrRefreshReplay):
		return apiProblem{status: http.StatusUnauthorized, code: apiCodeRefreshReplay, message: "refresh token replay detected"}
	case errors.Is(err, errForbidden):
		return apiProblem{status: http.StatusForbidden, code: apiCodeForbidden, message: "access to this resource is forbidden"}
	case errors.Is(err, space.ErrSpaceNotFound),
		errors.Is(err, space.ErrFeatureDataNotFound),
		errors.Is(err, plan.ErrPlanNotFound),
		errors.Is(err, approval.ErrNotFound):
		return apiProblem{status: http.StatusNotFound, code: apiCodeNotFound, message: "resource not found"}
	case errors.Is(err, space.ErrNoActiveSpace),
		errors.Is(err, plan.ErrNoActiveSpace),
		errors.Is(err, plan.ErrInvalidSpaceID):
		return apiProblem{status: http.StatusConflict, code: apiCodeNoActiveSpace, message: "no active learning space"}
	case errors.Is(err, space.ErrSpaceConflict),
		errors.Is(err, plan.ErrPlanConflict),
		errors.Is(err, errIdempotencyConflict),
		errors.Is(err, approval.ErrConflict),
		errors.Is(err, approval.ErrExpired),
		errors.Is(err, approval.ErrConsumed),
		errors.Is(err, approval.ErrMismatch):
		return apiProblem{status: http.StatusConflict, code: apiCodeIdempotencyConflict, message: "request conflict"}
	case errors.Is(err, errOperationInProgress):
		return apiProblem{status: http.StatusConflict, code: apiCodeOperationRunning, message: "the same operation is still in progress"}
	default:
		if problem, ok := classifyGRPCError(err); ok {
			return problem
		}
		return apiProblem{status: http.StatusInternalServerError, code: apiCodeInternal, message: "internal server error"}
	}
}

func classifyGRPCError(err error) (apiProblem, bool) {
	statusErr, ok := grpcstatus.FromError(err)
	if !ok {
		return apiProblem{}, false
	}
	message := strings.ToLower(strings.TrimSpace(statusErr.Message()))
	switch statusErr.Code() {
	case codes.NotFound:
		return apiProblem{status: http.StatusNotFound, code: apiCodeNotFound, message: "resource not found"}, true
	case codes.Unauthenticated:
		return apiProblem{status: http.StatusUnauthorized, code: apiCodeUnauthenticated, message: "internal authentication failed"}, true
	case codes.PermissionDenied:
		return apiProblem{status: http.StatusForbidden, code: apiCodeForbidden, message: "access to this resource is forbidden"}, true
	case codes.InvalidArgument:
		return apiProblem{status: http.StatusBadRequest, code: apiCodeInvalid, message: "invalid request or business rule violation"}, true
	case codes.ResourceExhausted:
		return apiProblem{status: http.StatusTooManyRequests, code: apiCodeRateLimited, message: "request rate limit exceeded"}, true
	case codes.AlreadyExists:
		return apiProblem{status: http.StatusConflict, code: apiCodeIdempotencyConflict, message: "request conflict"}, true
	case codes.DeadlineExceeded:
		return apiProblem{status: http.StatusGatewayTimeout, code: apiCodeAIServiceTimeout, message: "AI service timed out"}, true
	case codes.Unavailable:
		return apiProblem{status: http.StatusServiceUnavailable, code: apiCodeAIServiceUnavailable, message: "AI service is unavailable"}, true
	case codes.Canceled:
		return apiProblem{status: http.StatusConflict, code: apiCodeOperationRunning, message: "operation was cancelled"}, true
	case codes.Aborted:
		if strings.Contains(message, "lease") || strings.Contains(message, "generation") || strings.Contains(message, "fenc") {
			return apiProblem{status: http.StatusConflict, code: apiCodeLeaseRejected, message: "run lease is stale or revoked"}, true
		}
		return apiProblem{status: http.StatusConflict, code: apiCodeOperationRunning, message: "operation conflicts with another run"}, true
	case codes.FailedPrecondition:
		switch {
		case strings.Contains(message, "quick") || strings.Contains(message, "reader session"):
			return apiProblem{status: http.StatusConflict, code: apiCodeQuickSessionExpired, message: "quick reader session is absent or expired"}, true
		case strings.Contains(message, "judge"):
			return apiProblem{status: http.StatusConflict, code: apiCodeJudgeSessionExpired, message: "judge session is expired or completed"}, true
		case strings.Contains(message, "active space") || strings.Contains(message, "space"):
			return apiProblem{status: http.StatusConflict, code: apiCodeNoActiveSpace, message: "no active learning space"}, true
		case strings.Contains(message, "schema") || strings.Contains(message, "validation"):
			return apiProblem{status: http.StatusUnprocessableEntity, code: apiCodeSchemaInvalid, message: "AI output failed schema validation"}, true
		default:
			return apiProblem{status: http.StatusConflict, code: apiCodeRunStateRejected, message: "run state does not allow this operation"}, true
		}
	case codes.Internal, codes.Unknown, codes.DataLoss:
		return apiProblem{status: http.StatusBadGateway, code: apiCodeAIServiceFailed, message: "AI service failed"}, true
	default:
		return apiProblem{}, false
	}
}

func apiDecodeJSONObject(w http.ResponseWriter, r *http.Request, destination any) error {
	body, err := apiReadBody(w, r)
	if err != nil {
		return err
	}
	trimmed := bytes.TrimSpace(body)
	if len(trimmed) == 0 || trimmed[0] != '{' {
		return fmt.Errorf("%w: request body must be a JSON object", errInvalidRequest)
	}

	decoder := json.NewDecoder(bytes.NewReader(trimmed))
	decoder.DisallowUnknownFields()
	if err := decoder.Decode(destination); err != nil {
		return fmt.Errorf("%w: malformed JSON: %v", errInvalidRequest, err)
	}
	var trailing any
	if err := decoder.Decode(&trailing); !errors.Is(err, io.EOF) {
		return fmt.Errorf("%w: request body must contain exactly one JSON object", errInvalidRequest)
	}
	return nil
}

func apiReadJSONValue(w http.ResponseWriter, r *http.Request) (json.RawMessage, error) {
	body, err := apiReadBody(w, r)
	if err != nil {
		return nil, err
	}
	trimmed := bytes.TrimSpace(body)
	if len(trimmed) == 0 || !json.Valid(trimmed) {
		return nil, fmt.Errorf("%w: feature payload must be valid JSON", errInvalidRequest)
	}
	return append(json.RawMessage(nil), trimmed...), nil
}

func apiReadBody(w http.ResponseWriter, r *http.Request) ([]byte, error) {
	if r.Body == nil {
		return nil, fmt.Errorf("%w: request body is required", errInvalidRequest)
	}
	body, err := io.ReadAll(io.LimitReader(r.Body, apiMaxJSONBodyBytes+1))
	if err != nil {
		return nil, fmt.Errorf("%w: read request body: %v", errInvalidRequest, err)
	}
	if len(body) > apiMaxJSONBodyBytes {
		return nil, fmt.Errorf("%w: request body is too large", errInvalidRequest)
	}
	return body, nil
}

func apiRequireStrings(values ...string) bool {
	for _, value := range values {
		if strings.TrimSpace(value) == "" {
			return false
		}
	}
	return true
}

type apiDate struct {
	time.Time
}

func (d *apiDate) UnmarshalJSON(raw []byte) error {
	if bytes.Equal(bytes.TrimSpace(raw), []byte("null")) {
		return nil
	}
	var value string
	if err := json.Unmarshal(raw, &value); err != nil {
		return fmt.Errorf("targetDate must be a YYYY-MM-DD string: %w", err)
	}
	parsed, err := time.Parse("2006-01-02", value)
	if err != nil {
		return fmt.Errorf("targetDate must use YYYY-MM-DD: %w", err)
	}
	d.Time = parsed.UTC()
	return nil
}

func (d *apiDate) TimePointer() *time.Time {
	if d == nil || d.Time.IsZero() {
		return nil
	}
	value := d.Time.UTC()
	return &value
}

func apiFormatDate(value *time.Time) *string {
	if value == nil {
		return nil
	}
	formatted := value.UTC().Format("2006-01-02")
	return &formatted
}

func apiFormatTime(value time.Time) string {
	if value.IsZero() {
		return ""
	}
	return value.UTC().Format(time.RFC3339Nano)
}
