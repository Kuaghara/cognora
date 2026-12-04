// Package composition 是 business-api 唯一的依赖装配根，负责组装全部领域服务、传输层与优雅停机生命周期。
package composition

import (
	"context"

	"github.com/Kuaghara/cognora/business-api/internal/assistant"
	"github.com/Kuaghara/cognora/business-api/internal/plan"
	"github.com/Kuaghara/cognora/business-api/internal/space"
	"github.com/Kuaghara/cognora/business-api/internal/tool"
	grpctransport "github.com/Kuaghara/cognora/business-api/internal/transport/grpc"
)

type spaceAdapter struct {
	svc *space.Service
}

// ResolveActiveSpace 满足 photo/recite/wrongbook/recommendation/report/reading 的 SpaceResolver 窄接口。
func (a spaceAdapter) ResolveActiveSpace(ctx context.Context, userPublicID string) (string, error) {
	return a.svc.ResolveActiveSpaceID(ctx, userPublicID)
}

// LoadSpace 满足 assistant.SpaceContextLoader，同时聚合空间归属与助教人设供无状态 AI 使用。
func (a spaceAdapter) LoadSpace(ctx context.Context, actorPublicID, spacePublicID string) (assistant.SpaceInfo, error) {
	res, err := a.svc.ResolveSpace(ctx, actorPublicID, spacePublicID)
	if err != nil {
		return assistant.SpaceInfo{}, err
	}
	info := assistant.SpaceInfo{
		UserID:        res.UserID,
		SpaceID:       res.SpaceID,
		UserPublicID:  res.UserPublicID,
		SpacePublicID: res.SpacePublicID,
		Name:          res.Name,
		TemplateType:  res.TemplateType,
		Goal:          res.Goal,
		AssistantName: space.DefaultAssistantName,
	}
	if res.TargetDate != nil {
		info.TargetDate = res.TargetDate.UTC().Format("2006-01-02")
	}
	if p, pErr := a.svc.GetPersona(ctx, actorPublicID, res.SpacePublicID); pErr == nil {
		info.AssistantName = p.AssistantName
		info.AssistantBio = p.Bio
	}
	return info, nil
}

type planAdapter struct {
	svc *plan.Service
}

// CreateApprovedPlan 在调用方 DB.InTx 上下文内落库审批通过的 AI 计划与任务。
func (a planAdapter) CreateApprovedPlan(
	ctx context.Context,
	actorPublicID string,
	in assistant.ApprovedPlanInput,
) (assistant.ApprovedPlanResult, error) {
	tasks := make([]plan.TaskInput, 0, len(in.Tasks))
	for _, tk := range in.Tasks {
		tasks = append(tasks, plan.TaskInput{
			Title:           tk.Title,
			Date:            tk.Date,
			StartTime:       tk.StartTime,
			EndTime:         tk.EndTime,
			DurationMinutes: tk.DurationMinutes,
			Type:            tk.Type,
			Note:            tk.Note,
		})
	}
	created, err := a.svc.CreatePlanWithTasks(ctx, actorPublicID, plan.CreateInput{
		Title:       in.Title,
		Description: in.Description,
		PlanType:    in.PlanType,
		StartDate:   in.StartDate,
		EndDate:     in.EndDate,
		Source:      plan.SourceAI,
		IsLongTerm:  false,
		Tasks:       tasks,
	})
	if err != nil {
		return assistant.ApprovedPlanResult{}, err
	}
	return assistant.ApprovedPlanResult{
		PlanPublicID: created.PublicID,
		Title:        created.Title,
		StartDate:    created.StartDate.Format("2006-01-02"),
		EndDate:      created.EndDate.Format("2006-01-02"),
		TaskCount:    len(created.Tasks),
	}, nil
}

// DeleteApprovedPlan 在调用方 DB.InTx 上下文内软删除审批确认的学习计划。
func (a planAdapter) DeleteApprovedPlan(ctx context.Context, actorPublicID, planPublicID string) error {
	return a.svc.DeletePlan(ctx, actorPublicID, planPublicID)
}

// PreviewDeletePlan 返回删除学习计划前的只读影响摘要。
func (a planAdapter) PreviewDeletePlan(
	ctx context.Context,
	actorPublicID, planPublicID string,
) (assistant.PlanDeleteInfo, error) {
	prev, err := a.svc.PreviewDelete(ctx, actorPublicID, planPublicID)
	if err != nil {
		return assistant.PlanDeleteInfo{}, err
	}
	return assistant.PlanDeleteInfo{
		PlanPublicID: prev.PlanPublicID,
		Title:        prev.Title,
		StartDate:    prev.StartDate.Format("2006-01-02"),
		EndDate:      prev.EndDate.Format("2006-01-02"),
		TaskCount:    prev.TaskCount,
	}, nil
}

type toolAdapter struct {
	svc *tool.Service
}

// Execute 将反向 gRPC ToolCommand 转交给领域层 tool.Service。
func (a toolAdapter) Execute(ctx context.Context, cmd grpctransport.ToolCommand) (grpctransport.ToolOutcome, error) {
	out, err := a.svc.Execute(ctx, tool.Command{
		RequestID:      cmd.RequestID,
		RunID:          cmd.RunID,
		UserID:         cmd.UserID,
		SpaceID:        cmd.SpaceID,
		ToolName:       cmd.ToolName,
		ArgumentsJSON:  cmd.ArgumentsJSON,
		IdempotencyKey: cmd.IdempotencyKey,
		ArgumentsHash:  cmd.ArgumentsHash,
	})
	if err != nil {
		return grpctransport.ToolOutcome{}, err
	}
	return grpctransport.ToolOutcome{
		ResultJSON:   out.ResultJSON,
		IsError:      out.IsError,
		ErrorCode:    out.ErrorCode,
		ErrorMessage: out.ErrorMessage,
	}, nil
}
