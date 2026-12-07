package assistant

import (
	"context"
	"crypto/subtle"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

const (
	toolPlanGenerate      = "plan_generate"
	toolPlanDeletePreview = "plan_delete_preview"
	maxDraftDays          = 30
)

var cstZone = time.FixedZone("Asia/Shanghai", 8*3600)

// ResolveApproval 在单库本地事务内校验并执行高风险审批动作，提交后发起无工具的 APPROVAL_SUMMARY 总结流。
func (s *Service) ResolveApproval(
	ctx context.Context,
	actorPublicID, convID, runID string,
	in ApproveInput,
) (*StreamHandle, error) {
	if !in.Decision.Valid() {
		return nil, apperr.Invalid("审批决定必须为 APPROVE 或 REJECT")
	}
	if in.SequenceNo == 0 {
		return nil, apperr.Invalid("sequenceNo 必须大于 0")
	}
	sp, err := s.spaces.LoadSpace(ctx, actorPublicID, "")
	if err != nil {
		return nil, err
	}
	if s.runs.ActiveCount() >= s.cfg.MaxConcurrentRuns {
		return nil, ErrRunBusy
	}
	reqID := strings.TrimSpace(in.RequestID)
	if reqID == "" {
		reqID = cognorautil.RequestIDFrom(ctx)
	}
	if reqID == "" {
		reqID = cognorautil.NewPrefixedID("req")
	}

	cid := strings.TrimSpace(convID)
	rid := strings.TrimSpace(runID)
	plan, expiredErr, err := s.commitApprovalTx(ctx, sp, cid, rid, in, reqID)
	if expiredErr != nil {
		s.runs.Evict(rid)
		s.invalidateConvCtx(ctx, cid)
		return nil, expiredErr
	}
	if errors.Is(err, apperr.ErrDuplicate) {
		return nil, ErrActiveRunConflict
	}
	if err != nil {
		return nil, err
	}
	s.invalidateConvCtx(ctx, plan.Conv.ID)
	return s.startPreparedTurn(ctx, plan)
}

func (s *Service) commitApprovalTx(
	ctx context.Context,
	sp SpaceInfo,
	convID, runID string,
	in ApproveInput,
	reqID string,
) (turnPlan, error, error) {
	txCtx, cancel := context.WithTimeout(ctx, s.cfg.DBCommitTimeout)
	defer cancel()

	var (
		plan       turnPlan
		expiredErr error
	)
	now := s.clock.Now().UTC()
	txErr := s.runTx(txCtx, func(innerCtx context.Context) error {
		conv, err := s.repo.LockConvForUpdate(innerCtx, sp.UserID, sp.SpaceID, convID)
		if errors.Is(err, apperr.ErrNotFound) {
			return ErrConvNotFound
		}
		if err != nil {
			return err
		}
		run, err := s.repo.LockRunForUpdate(innerCtx, sp.UserID, runID)
		if errors.Is(err, apperr.ErrNotFound) {
			return ErrRunNotFound
		}
		if err != nil {
			return err
		}
		if run.ConversationID != conv.ID {
			return ErrRunNotFound
		}
		if conv.ActiveRunID == nil || *conv.ActiveRunID != run.ID {
			return ErrInvalidRunState
		}
		pa, err := s.repo.LockPendingAction(innerCtx, run.ID, in.SequenceNo)
		if errors.Is(err, apperr.ErrNotFound) {
			return ErrPendingNotFound
		}
		if err != nil {
			return err
		}
		if pa.UserID != sp.UserID || pa.SpaceID != sp.SpaceID {
			return ErrPendingNotFound
		}
		if run.Status != RunWaitingApproval || pa.Status != PendingWait {
			return ErrInvalidRunState
		}
		if now.After(pa.ExpiresAt) || (run.WaitingDeadline != nil && now.After(*run.WaitingDeadline)) {
			if expErr := s.expireWaitingRunTx(innerCtx, run, sp.UserPublicID, now); expErr != nil {
				return expErr
			}
			expiredErr = ErrApprovalExpired
			return nil
		}
		if err := verifyPayloadHash(pa.ArgumentsJSON, pa.PayloadHash); err != nil {
			return err
		}
		return s.applyApprovalInTx(innerCtx, sp, conv, run, pa, in, reqID, now, &plan)
	})
	return plan, expiredErr, txErr
}

func (s *Service) applyApprovalInTx(
	txCtx context.Context,
	sp SpaceInfo,
	conv Conversation,
	run Run,
	pa PendingAction,
	in ApproveInput,
	reqID string,
	now time.Time,
	out *turnPlan,
) error {
	var (
		targetPending = PendingRejected
		decision      = ai.DecisionRejected
		eventType     = "APPROVAL_REJECTED"
		resultJSON    = json.RawMessage(`{"status":"REJECTED"}`)
	)
	if in.Decision == ActionApprove {
		execRes, err := s.executeApprovedAction(txCtx, sp, pa)
		if err != nil {
			return err
		}
		targetPending = PendingConsumed
		decision = ai.DecisionApproved
		eventType = "APPROVAL_APPROVED"
		resultJSON = execRes
	}
	if err := s.repo.UpdatePendingStatus(txCtx, pa.RunID, pa.SequenceNo, targetPending, now); err != nil {
		return err
	}

	prevVer := run.StateVersion
	reqCopy := reqID
	run.Status = RunRunning
	run.LastRequestID = &reqCopy
	run.StateVersion = prevVer + 1
	run.ResumeCount++
	run.WaitingKind = nil
	run.WaitingSince = nil
	run.WaitingDeadline = nil
	run.UpdatedAt = now
	if err := s.repo.UpdateRun(txCtx, run); err != nil {
		return err
	}
	turnID := cognorautil.NewPrefixedID("turn")
	if err := s.repo.InsertRunTurn(txCtx, RunTurn{
		ID:                 turnID,
		RunID:              run.ID,
		RequestID:          reqID,
		InputKind:          string(ai.TurnApprovalSummary),
		StateVersionBefore: prevVer,
		Status:             "RUNNING",
		StartedAt:          now,
	}); err != nil {
		return err
	}
	if err := s.repo.InsertTransition(txCtx, RunTransition{
		ID:         cognorautil.NewPrefixedID("tr"),
		RunID:      run.ID,
		FromStatus: string(RunWaitingApproval),
		ToStatus:   string(RunRunning),
		EventType:  eventType,
		ActorType:  "USER",
		ActorID:    sp.UserPublicID,
		CreatedAt:  now,
	}); err != nil {
		return err
	}
	*out = turnPlan{
		Space:        sp,
		Conv:         conv,
		Run:          run,
		TurnID:       turnID,
		RequestID:    reqID,
		TurnMode:     ai.TurnApprovalSummary,
		UserInput:    strings.TrimSpace(in.Content),
		AllowedTools: nil,
		ApprovalOutcome: &ai.ApprovalOutcome{
			SequenceNo:  int32(pa.SequenceNo),
			ToolName:    pa.ToolName,
			Decision:    decision,
			ResultJSON:  string(resultJSON),
			PreviewJSON: string(pa.PreviewJSON),
		},
	}
	return nil
}

func (s *Service) executeApprovedAction(
	txCtx context.Context,
	sp SpaceInfo,
	pa PendingAction,
) (json.RawMessage, error) {
	if s.plans == nil {
		return nil, apperr.Internal(errors.New("plan approver is not configured"))
	}
	switch pa.ToolName {
	case toolPlanGenerate:
		// 使用待审批记录创建时间计算 CST 起止日期，确保跨零点审批与预览草案完全一致。
		input, err := parsePlanDraftArgs(pa.ArgumentsJSON, pa.CreatedAt)
		if err != nil {
			return nil, err
		}
		res, err := s.plans.CreateApprovedPlan(txCtx, sp.UserPublicID, input)
		if err != nil {
			return nil, err
		}
		return marshalCanonical(res)
	case toolPlanDeletePreview:
		planID, err := parseDeletePlanID(pa.ArgumentsJSON)
		if err != nil {
			return nil, err
		}
		if err := s.plans.DeleteApprovedPlan(txCtx, sp.UserPublicID, planID); err != nil {
			return nil, err
		}
		return marshalCanonical(map[string]any{"planPublicId": planID, "deleted": true})
	default:
		return nil, apperr.Invalid(fmt.Sprintf("不支持审批执行该工具: %s", pa.ToolName))
	}
}

func (s *Service) buildPendingFromPause(plan turnPlan, raw string, now time.Time) (PendingAction, error) {
	var body struct {
		ToolName  string          `json:"toolName"`
		Arguments json.RawMessage `json:"arguments"`
	}
	if err := json.Unmarshal([]byte(raw), &body); err != nil {
		return PendingAction{}, apperr.Invalid("待审批载荷格式不合法")
	}
	toolName := strings.TrimSpace(body.ToolName)
	if toolName != toolPlanGenerate && toolName != toolPlanDeletePreview {
		return PendingAction{}, apperr.Invalid("未知的高风险审批工具")
	}
	canonArgs, hash, err := hashCanonicalJSON(body.Arguments)
	if err != nil {
		return PendingAction{}, apperr.Invalid("待审批参数必须是合法 JSON")
	}
	preview, err := s.buildApprovalPreview(plan.Space.UserPublicID, toolName, canonArgs, now)
	if err != nil {
		return PendingAction{}, err
	}
	return PendingAction{
		RunID:         plan.Run.ID,
		UserID:        plan.Space.UserID,
		SpaceID:       plan.Space.SpaceID,
		ToolName:      toolName,
		ArgumentsJSON: canonArgs,
		PayloadHash:   hash,
		PreviewJSON:   preview,
		Status:        PendingWait,
		CreatedAt:     now,
		ExpiresAt:     now.Add(s.cfg.WaitingApprovalTTL),
	}, nil
}

func (s *Service) buildApprovalPreview(
	actorPublicID, toolName string,
	canonArgs json.RawMessage,
	now time.Time,
) (json.RawMessage, error) {
	if toolName == toolPlanGenerate {
		draft, err := parsePlanDraftArgs(canonArgs, now)
		if err != nil {
			return nil, err
		}
		return marshalCanonical(map[string]any{
			"title":     draft.Title,
			"startDate": draft.StartDate.Format("2006-01-02"),
			"endDate":   draft.EndDate.Format("2006-01-02"),
			"taskCount": len(draft.Tasks),
		})
	}
	planID, err := parseDeletePlanID(canonArgs)
	if err != nil {
		return nil, err
	}
	if s.plans != nil {
		pCtx, cancel := context.WithTimeout(context.Background(), s.cfg.DBCommitTimeout)
		defer cancel()
		if info, pErr := s.plans.PreviewDeletePlan(pCtx, actorPublicID, planID); pErr == nil {
			return marshalCanonical(info)
		}
	}
	return marshalCanonical(map[string]any{"planPublicId": planID})
}

func verifyPayloadHash(argsJSON json.RawMessage, expectedHash string) error {
	_, actual, err := hashCanonicalJSON(argsJSON)
	if err != nil {
		return ErrApprovalTampered
	}
	if subtle.ConstantTimeCompare([]byte(actual), []byte(expectedHash)) != 1 {
		return ErrApprovalTampered
	}
	return nil
}
