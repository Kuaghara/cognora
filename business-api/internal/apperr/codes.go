// Package apperr 定义全站统一契约错误码、HTTP 状态码映射与业务错误载体。
package apperr

// 全站统一契约错误码（与 docs/03-api-and-data-contracts.md 对齐）。
const (
	CodeInvalid          = 4000
	CodeUnauthenticated  = 4010
	CodeTokenReplayed    = 4011
	CodeWSTicketInvalid  = 4012
	CodeForbidden        = 4030
	CodeNotFound         = 4040
	CodeNoActiveSpace    = 4091
	CodeDedupConflict    = 4092
	CodeRunConflict      = 4093
	CodePhotoRefExpired  = 4094
	CodeInvalidRunState  = 4095
	CodeWrongIDExhausted = 4098
	CodeAISchemaInvalid  = 4220
	CodeRateLimited      = 4290
	CodeInternal         = 5000
	CodeUpstreamFailed   = 5020
	CodeUpstreamTimeout  = 5021
	CodeUpstreamDown     = 5023
)

const (
	httpBadRequest          = 400
	httpUnauthorized        = 401
	httpForbidden           = 403
	httpNotFound            = 404
	httpConflict            = 409
	httpUnprocessableEntity = 422
	httpTooManyRequests     = 429
	httpInternalError       = 500
	httpBadGateway          = 502
	httpServiceUnavailable  = 503
	httpGatewayTimeout      = 504
)

var codeHTTPStatus = map[int]int{
	CodeInvalid:          httpBadRequest,
	CodeUnauthenticated:  httpUnauthorized,
	CodeTokenReplayed:    httpUnauthorized,
	CodeWSTicketInvalid:  httpUnauthorized,
	CodeForbidden:        httpForbidden,
	CodeNotFound:         httpNotFound,
	CodeNoActiveSpace:    httpConflict,
	CodeDedupConflict:    httpConflict,
	CodeRunConflict:      httpConflict,
	CodePhotoRefExpired:  httpConflict,
	CodeInvalidRunState:  httpConflict,
	CodeWrongIDExhausted: httpConflict,
	CodeAISchemaInvalid:  httpUnprocessableEntity,
	CodeRateLimited:      httpTooManyRequests,
	CodeInternal:         httpInternalError,
	CodeUpstreamFailed:   httpBadGateway,
	CodeUpstreamTimeout:  httpGatewayTimeout,
	CodeUpstreamDown:     httpServiceUnavailable,
}

// HTTPStatusOf 返回契约错误码对应的 HTTP 状态码，未知码回退 500。
func HTTPStatusOf(code int) int {
	if status, ok := codeHTTPStatus[code]; ok {
		return status
	}
	return httpInternalError
}
