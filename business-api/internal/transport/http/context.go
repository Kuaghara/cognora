// Package httptransport 提供基于 chi/v5 的统一 HTTP 接入底座、中间件、SSE 写入器与 WS 升级器。
package httptransport

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"time"

	"github.com/go-chi/chi/v5"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

const (
	// DefaultMaxJSONBytes 限制普通 JSON 请求体上限为 1 MB。
	DefaultMaxJSONBytes int64 = 1 << 20
	// MaxPhotoBytes 限制拍照上传接口原始请求体上限为 5 MB。
	MaxPhotoBytes int64 = 5 << 20
)

// Envelope 为全站非流式 REST 接口的统一 JSON 响应信封。
type Envelope struct {
	Code      int    `json:"code"`
	Message   string `json:"message"`
	Data      any    `json:"data"`
	RequestID string `json:"requestId"`
	Timestamp string `json:"timestamp"`
}

// Validator 由请求结构体按需实现，Bind 解码后自动触发校验。
type Validator interface {
	Validate() error
}

// Context 包装单次 HTTP 请求，统一提供身份、收参校验与标准信封响应能力。
type Context struct {
	w         http.ResponseWriter
	r         *http.Request
	userID    string
	requestID string
	maxBody   int64
	clock     cognorautil.Clock
}

// Ctx 返回请求上下文。
func (c *Context) Ctx() context.Context { return c.r.Context() }

// UserID 返回已通过 Bearer JWT 鉴权的用户 publicId。
func (c *Context) UserID() string { return c.userID }

// RequestID 返回当前请求追踪标识。
func (c *Context) RequestID() string { return c.requestID }

// Param 读取 chi 路由路径参数。
func (c *Context) Param(key string) string { return chi.URLParam(c.r, key) }

// Query 读取 URL 查询参数。
func (c *Context) Query(key string) string { return c.r.URL.Query().Get(key) }

// Header 读取请求头。
func (c *Context) Header(key string) string { return c.r.Header.Get(key) }

// Writer 返回底层 http.ResponseWriter（供 SSE / WS 路由使用）。
func (c *Context) Writer() http.ResponseWriter { return c.w }

// Request 返回底层 *http.Request。
func (c *Context) Request() *http.Request { return c.r }

// Bind 以 1 MB 上限与 DisallowUnknownFields 解码 JSON 请求体，并触发可选 Validator 校验。
func (c *Context) Bind(dst any) error {
	limit := c.maxBody
	if limit <= 0 {
		limit = DefaultMaxJSONBytes
	}
	body := http.MaxBytesReader(c.w, c.r.Body, limit)
	dec := json.NewDecoder(body)
	dec.DisallowUnknownFields()

	if err := dec.Decode(dst); err != nil {
		return mapBindError(err)
	}
	var extra any
	if err := dec.Decode(&extra); !errors.Is(err, io.EOF) {
		return apperr.Invalid("请求体仅允许包含单个 JSON 对象")
	}
	if v, ok := dst.(Validator); ok {
		if err := v.Validate(); err != nil {
			var bizErr *apperr.Error
			if errors.As(err, &bizErr) {
				return bizErr
			}
			return apperr.Invalid(err.Error())
		}
	}
	return nil
}

// ReadBytes 按显式字节上限读取原始二进制请求体（如 5 MB 拍照上传）。
func (c *Context) ReadBytes(limit int64) ([]byte, error) {
	if limit <= 0 {
		limit = MaxPhotoBytes
	}
	reader := http.MaxBytesReader(c.w, c.r.Body, limit)
	data, err := io.ReadAll(reader)
	if err != nil {
		var maxErr *http.MaxBytesError
		if errors.As(err, &maxErr) {
			return nil, apperr.Invalid("上传文件超过体积上限")
		}
		return nil, apperr.Invalid("读取请求体失败")
	}
	return data, nil
}

// OK 输出 code=0 的标准成功 JSON 信封。
func (c *Context) OK(data any) error {
	return c.WriteEnvelope(http.StatusOK, 0, "OK", data)
}

// WriteEnvelope 写出指定 HTTP 状态码与契约码的统一 JSON 信封。
func (c *Context) WriteEnvelope(status, code int, msg string, data any) error {
	clk := c.clock
	if clk == nil {
		clk = cognorautil.RealClock{}
	}
	env := Envelope{
		Code:      code,
		Message:   msg,
		Data:      data,
		RequestID: c.requestID,
		Timestamp: clk.Now().UTC().Format(time.RFC3339),
	}
	c.w.Header().Set("Content-Type", "application/json; charset=utf-8")
	c.w.WriteHeader(status)
	return json.NewEncoder(c.w).Encode(env)
}

func mapBindError(err error) error {
	var maxErr *http.MaxBytesError
	if errors.As(err, &maxErr) {
		return apperr.Invalid("请求体超过大小限制")
	}
	if errors.Is(err, io.EOF) {
		return apperr.Invalid("请求体不能为空")
	}
	return apperr.Invalid("请求参数格式不合法")
}
