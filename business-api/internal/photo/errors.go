package photo

import "github.com/Kuaghara/cognora/business-api/internal/apperr"

// 拍照领域对外契约错误哨兵，统一映射至 docs/03 错误码表。
var (
	// ErrPhotoRefExpired 表示判题会话或 Redis 30m 临时参考解已过期/已完成（409 / 4094）。
	ErrPhotoRefExpired = apperr.ErrPhotoRefExpired
	// ErrSessionConflict 表示同一判题会话存在并发提交（409 / 4093）。
	ErrSessionConflict = apperr.New(apperr.CodeRunConflict, "当前判题会话正在处理中，请勿重复提交")
	// ErrImageTooLarge 表示上传图片超过 5 MB 体积硬上限（400 / 4000）。
	ErrImageTooLarge = apperr.Invalid("上传图片大小不能超过 5 MB")
	// ErrInvalidInput 表示拍照参数校验失败（400 / 4000）。
	ErrInvalidInput = apperr.Invalid("拍照请求参数不合法")
	// ErrNotFound 表示题记录或判题会话不存在或无权访问（404 / 4040）。
	ErrNotFound = apperr.ErrNotFound
	// ErrNoActiveSpace 表示用户尚无激活学习空间（409 / 4091）。
	ErrNoActiveSpace = apperr.ErrNoActiveSpace
	// ErrAISchema 表示 AI 返回的解题或判题 JSON 无法通过契约校验（422 / 4220）。
	ErrAISchema = apperr.New(apperr.CodeAISchemaInvalid, "AI 返回的拍照结果格式不合法")
)
