package httptransport

import (
	"errors"
	"log/slog"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
)

// writeErr 是 HTTP 接入层唯一错误出口：映射 *apperr.Error 且绝不对外泄漏堆栈或 SQL。
func writeErr(c *Context, logger *slog.Logger, err error) {
	var bizErr *apperr.Error
	if errors.As(err, &bizErr) {
		if bizErr.HTTPStatus >= 500 && logger != nil {
			logger.Error("request failed",
				slog.String("request_id", c.requestID),
				slog.Int("code", bizErr.Code),
				slog.Any("cause", bizErr.Cause),
			)
		}
		_ = c.WriteEnvelope(bizErr.HTTPStatus, bizErr.Code, bizErr.Message, nil)
		return
	}
	if logger != nil {
		logger.Error("unhandled request error",
			slog.String("request_id", c.requestID),
			slog.Any("err", err),
		)
	}
	_ = c.WriteEnvelope(apperr.ErrInternal.HTTPStatus, apperr.CodeInternal, apperr.ErrInternal.Message, nil)
}
