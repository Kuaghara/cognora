package apperr

import (
	"errors"
	"fmt"
)

// Error 表示对外可映射为统一契约信封的业务或边界错误。
type Error struct {
	Code       int
	HTTPStatus int
	Message    string
	Cause      error
}

// 通用存储哨兵与高频契约错误哨兵，便于跨层通过 errors.Is 判断。
var (
	ErrNotFound         = New(CodeNotFound, "资源不存在")
	ErrDuplicate        = errors.New("duplicate record")
	ErrForbidden        = New(CodeForbidden, "无权访问该资源")
	ErrUnauthenticated  = New(CodeUnauthenticated, "未认证或凭据无效")
	ErrTokenReplayed    = New(CodeTokenReplayed, "刷新令牌已失效，请重新登录")
	ErrWSTicketInvalid  = New(CodeWSTicketInvalid, "WebSocket 票据无效或已过期")
	ErrNoActiveSpace    = New(CodeNoActiveSpace, "请先创建或激活学习空间")
	ErrDedupConflict    = New(CodeDedupConflict, "请勿重复提交")
	ErrConflict         = New(CodeRunConflict, "当前存在并发操作冲突")
	ErrPhotoRefExpired  = New(CodePhotoRefExpired, "判题参考解已过期或已完成，请重新拍题")
	ErrInvalidRunState  = New(CodeInvalidRunState, "当前状态不允许此操作")
	ErrWrongIDExhausted = New(CodeWrongIDExhausted, "错题标识分段已耗尽")
	ErrRateLimited      = New(CodeRateLimited, "请求过于频繁，请稍后重试")
	ErrInternal         = New(CodeInternal, "服务内部异常")
)

// New 构造不带底层原因的契约错误。
func New(code int, msg string) *Error {
	return &Error{
		Code:       code,
		HTTPStatus: HTTPStatusOf(code),
		Message:    msg,
	}
}

// Wrap 构造携带底层原因的契约错误，日志可追踪但对外不泄漏原文。
func Wrap(code int, msg string, cause error) *Error {
	return &Error{
		Code:       code,
		HTTPStatus: HTTPStatusOf(code),
		Message:    msg,
		Cause:      cause,
	}
}

// Error 返回供日志记录的错误摘要。
func (e *Error) Error() string {
	if e == nil {
		return ""
	}
	if e.Cause != nil {
		return fmt.Sprintf("[%d] %s: %v", e.Code, e.Message, e.Cause)
	}
	return fmt.Sprintf("[%d] %s", e.Code, e.Message)
}

// Unwrap 暴露底层 cause 以支持标准库 errors.Is / errors.As。
func (e *Error) Unwrap() error {
	if e == nil {
		return nil
	}
	return e.Cause
}

// Is 按契约码匹配同类型 Error，避免派生新文案后破坏哨兵判断。
func (e *Error) Is(target error) bool {
	var other *Error
	if !errors.As(target, &other) || e == nil || other == nil {
		return false
	}
	return e.Code == other.Code
}

// WithMessage 返回替换对外提示后的浅拷贝，不修改原哨兵对象。
func (e *Error) WithMessage(msg string) *Error {
	return &Error{
		Code:       e.Code,
		HTTPStatus: e.HTTPStatus,
		Message:    msg,
		Cause:      e.Cause,
	}
}

// WithCause 返回附加底层原因后的浅拷贝，不修改原哨兵对象。
func (e *Error) WithCause(cause error) *Error {
	return &Error{
		Code:       e.Code,
		HTTPStatus: e.HTTPStatus,
		Message:    e.Message,
		Cause:      cause,
	}
}

// Invalid 构造 4000 参数或业务规则错误。
func Invalid(msg string) *Error { return New(CodeInvalid, msg) }

// Unauthenticated 构造 4010 未认证错误。
func Unauthenticated(msg string) *Error { return New(CodeUnauthenticated, msg) }

// Forbidden 构造 4030 无权访问错误。
func Forbidden(msg string) *Error { return New(CodeForbidden, msg) }

// NotFound 构造 4040 资源不存在错误。
func NotFound(msg string) *Error { return New(CodeNotFound, msg) }

// NoActiveSpace 构造 4091 无激活学习空间错误。
func NoActiveSpace() *Error { return ErrNoActiveSpace }

// DedupConflict 构造 4092 重复提交防重错误。
func DedupConflict() *Error { return ErrDedupConflict }

// RunConflict 构造 4093 并发执行冲突错误。
func RunConflict(msg string) *Error { return New(CodeRunConflict, msg) }

// PhotoRefExpired 构造 4094 判题参考解过期错误。
func PhotoRefExpired() *Error { return ErrPhotoRefExpired }

// InvalidRunState 构造 4095 状态不允许错误。
func InvalidRunState(msg string) *Error { return New(CodeInvalidRunState, msg) }

// RateLimited 构造 4290 限流错误。
func RateLimited(msg string) *Error { return New(CodeRateLimited, msg) }

// Internal 构造 5000 未预期系统异常。
func Internal(cause error) *Error { return Wrap(CodeInternal, "服务内部异常", cause) }

// UpstreamFailed 构造 5020 上游 AI 服务调用失败错误。
func UpstreamFailed(msg string, cause error) *Error { return Wrap(CodeUpstreamFailed, msg, cause) }

// UpstreamTimeout 构造 5021 上游超时错误。
func UpstreamTimeout(msg string, cause error) *Error { return Wrap(CodeUpstreamTimeout, msg, cause) }

// UpstreamDown 构造 5023 上游服务不可用错误。
func UpstreamDown(msg string, cause error) *Error { return Wrap(CodeUpstreamDown, msg, cause) }
