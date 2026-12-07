package cognorautil

import (
	"context"
	"io"
	"log/slog"
	"os"
)

type reqIDKey struct{}

// NewLogger 创建输出标准 JSON 的 *slog.Logger。
func NewLogger(w io.Writer, level slog.Level) *slog.Logger {
	if w == nil {
		w = os.Stdout
	}
	handler := slog.NewJSONHandler(w, &slog.HandlerOptions{Level: level})
	return slog.New(handler)
}

// WithRequestID 将请求追踪 ID 写入上下文。
func WithRequestID(ctx context.Context, reqID string) context.Context {
	return context.WithValue(ctx, reqIDKey{}, reqID)
}

// RequestIDFrom 从上下文提取请求追踪 ID。
func RequestIDFrom(ctx context.Context) string {
	if ctx == nil {
		return ""
	}
	val, _ := ctx.Value(reqIDKey{}).(string)
	return val
}
