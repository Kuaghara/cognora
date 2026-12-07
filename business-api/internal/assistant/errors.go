package assistant

import "github.com/Kuaghara/cognora/business-api/internal/apperr"

var (
	// ErrConvNotFound 表示会话不存在或不属于当前用户与空间（统一 4040 遮蔽）。
	ErrConvNotFound = apperr.NotFound("对话会话不存在")
	// ErrRunNotFound 表示运行实例不存在或归属不匹配（统一 4040 遮蔽）。
	ErrRunNotFound = apperr.NotFound("对话运行记录不存在")
	// ErrPendingNotFound 表示待审批动作不存在或归属不匹配。
	ErrPendingNotFound = apperr.NotFound("待审批操作不存在")
	// ErrActiveRunConflict 表示同一会话已有运行中的任务。
	ErrActiveRunConflict = apperr.RunConflict("当前会话已有正在生成的任务，请等待完成或先停止")
	// ErrRunBusy 表示全局并发活跃 Run 已达上限（50）。
	ErrRunBusy = apperr.RunConflict("当前并发对话任务已满，请稍后重试")
	// ErrInvalidRunState 表示当前 Run 状态不允许此操作。
	ErrInvalidRunState = apperr.ErrInvalidRunState
	// ErrApprovalExpired 表示待审批动作已超时过期。
	ErrApprovalExpired = apperr.ErrInvalidRunState.WithMessage("待审批操作已过期，请重新发起")
	// ErrApprovalTampered 表示待审批载荷哈希校验失败。
	ErrApprovalTampered = apperr.ErrInvalidRunState.WithMessage("待审批操作参数校验失败")
	// ErrInputExpired 表示等待用户补充信息已超时过期。
	ErrInputExpired = apperr.ErrInvalidRunState.WithMessage("等待补充信息已超时，请重新提问")
)
