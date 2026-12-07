package recite

import "github.com/Kuaghara/cognora/business-api/internal/apperr"

// 背诵领域对外契约错误哨兵，统一映射至 docs/03 错误码表。
var (
	// ErrNotFound 表示背诵文章、检查会话或记录不存在或无权访问（404 / 4040）。
	ErrNotFound = apperr.ErrNotFound
	// ErrNoActiveSpace 表示用户没有激活学习空间（409 / 4091）。
	ErrNoActiveSpace = apperr.ErrNoActiveSpace
	// ErrInvalidInput 表示文章或检查参数不合法（400 / 4000）。
	ErrInvalidInput = apperr.Invalid("背诵请求参数不合法")
	// ErrInvalidASR 表示语音转写文本为空或置信度越界（400 / 4000）。
	ErrInvalidASR = apperr.Invalid("语音识别结果无效")
	// ErrWSTicketInvalid 表示 WebSocket 票据无效、已消费、过期或不匹配（401 / 4012）。
	ErrWSTicketInvalid = apperr.ErrWSTicketInvalid
	// ErrAudioTooLarge 表示上传音频超过 10 MB 或 120 秒上限（400 / 4000）。
	ErrAudioTooLarge = apperr.Invalid("上传音频超过 10 MB 或 120 秒上限")
	// ErrSessionExpired 表示背诵检查会话已过期（409 / 4095）。
	ErrSessionExpired = apperr.InvalidRunState("背诵检查会话已过期")
	// ErrSessionConflict 表示同一背诵会话正在结算中（409 / 4093）。
	ErrSessionConflict = apperr.RunConflict("背诵检查正在计算中，请勿重复提交")
	// ErrInvalidState 表示当前会话状态不允许此操作（409 / 4095）。
	ErrInvalidState = apperr.ErrInvalidRunState
	// ErrConfirmRequired 表示准确率低于 90% 时必须由用户显式确认入库（400 / 4000）。
	ErrConfirmRequired = apperr.Invalid("准确率低于 90%，需要用户显式确认后入库")
	// ErrIdempotencyConflict 表示同一幂等键对应了不同的确认请求载荷（409 / 4092）。
	ErrIdempotencyConflict = apperr.ErrDedupConflict
)
