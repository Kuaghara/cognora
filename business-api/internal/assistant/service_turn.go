package assistant

import (
	"context"
	"errors"
	"strings"
	"unicode/utf8"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

// SendMessage 抢占会话互斥锁（或续跑 WAITING_INPUT），异步启动后台 Run 并返回实时订阅句柄。
func (s *Service) SendMessage(
	ctx context.Context,
	actorPublicID, convID string,
	in SendMsgInput,
) (*StreamHandle, error) {
	content, clientMsgID, reqID, err := validateMsgInput(ctx, in.Content, in.ClientMessageID, in.RequestID)
	if err != nil {
		return nil, err
	}
	sp, err := s.spaces.LoadSpace(ctx, actorPublicID, "")
	if err != nil {
		return nil, err
	}
	cid := strings.TrimSpace(convID)

	// 幂等快路径：相同 (conversation_id, client_message_id) 或 origin_request_id 直接复接或回放。
	if handle, hit, idErr := s.lookupIdempotent(ctx, sp, cid, clientMsgID, reqID); idErr != nil {
		return nil, idErr
	} else if hit {
		return handle, nil
	}
	if s.runs.ActiveCount() >= s.cfg.MaxConcurrentRuns {
		return nil, ErrRunBusy
	}

	plan, expiredErr, err := s.prepareSendTx(ctx, sp, cid, content, clientMsgID, reqID, in.ExpectedStateVersion)
	if expiredErr != nil {
		s.runs.Evict(plan.Run.ID)
		s.invalidateConvCtx(ctx, cid)
		return nil, expiredErr
	}
	if errors.Is(err, apperr.ErrDuplicate) {
		if handle, hit, idErr := s.lookupIdempotent(ctx, sp, cid, clientMsgID, reqID); idErr == nil && hit {
			return handle, nil
		}
		return nil, ErrActiveRunConflict
	}
	if err != nil {
		return nil, err
	}
	return s.startPreparedTurn(ctx, plan)
}

// ResumeInput 显式恢复指定 WAITING_INPUT 状态的 Run，强校验 state_version 与 waiting_deadline。
func (s *Service) ResumeInput(
	ctx context.Context,
	actorPublicID, convID, runID string,
	in ResumeInputReq,
) (*StreamHandle, error) {
	content, clientMsgID, reqID, err := validateMsgInput(ctx, in.Content, in.ClientMessageID, in.RequestID)
	if err != nil {
		return nil, err
	}
	sp, err := s.spaces.LoadSpace(ctx, actorPublicID, "")
	if err != nil {
		return nil, err
	}
	if s.runs.ActiveCount() >= s.cfg.MaxConcurrentRuns {
		return nil, ErrRunBusy
	}
	cid := strings.TrimSpace(convID)
	rid := strings.TrimSpace(runID)

	plan, expiredErr, err := s.prepareResumeTx(
		ctx, sp, cid, rid, content, clientMsgID, reqID, in.ExpectedStateVersion,
	)
	if expiredErr != nil {
		s.runs.Evict(rid)
		s.invalidateConvCtx(ctx, cid)
		return nil, expiredErr
	}
	if errors.Is(err, apperr.ErrDuplicate) {
		if stream, ok := s.runs.Lookup(rid, sp.UserID, sp.SpaceID); ok {
			return liveHandle(rid, cid, reqID, stream, 0), nil
		}
		return nil, ErrActiveRunConflict
	}
	if err != nil {
		return nil, err
	}
	return s.startPreparedTurn(ctx, plan)
}

// Subscribe 按 afterSeq 订阅活跃或 60s 保留期内的 RunStream；若已过期淘汰则从 MySQL 回放终态。
func (s *Service) Subscribe(
	ctx context.Context,
	actorPublicID, runID string,
	afterSeq int64,
) (*StreamHandle, error) {
	if afterSeq < 0 {
		afterSeq = 0
	}
	sp, err := s.spaces.LoadSpace(ctx, actorPublicID, "")
	if err != nil {
		return nil, err
	}
	rid := strings.TrimSpace(runID)
	run, err := s.repo.GetRun(ctx, sp.UserID, rid)
	if errors.Is(err, apperr.ErrNotFound) {
		return nil, ErrRunNotFound
	}
	if err != nil {
		return nil, err
	}
	if _, err := s.repo.GetConv(ctx, sp.UserID, sp.SpaceID, run.ConversationID); err != nil {
		return nil, ErrRunNotFound
	}
	if stream, ok := s.runs.Lookup(run.ID, sp.UserID, sp.SpaceID); ok {
		return liveHandle(run.ID, run.ConversationID, requestIDOf(run), stream, afterSeq), nil
	}
	return s.buildDBReplayHandle(ctx, sp.UserID, run)
}

// CancelRun 显式停止后台 Run；若正在执行则取消上下文并等待落库 CANCELLED，挂起态则直接事务终止。
func (s *Service) CancelRun(ctx context.Context, actorPublicID, runID string) (Run, error) {
	sp, err := s.spaces.LoadSpace(ctx, actorPublicID, "")
	if err != nil {
		return Run{}, err
	}
	rid := strings.TrimSpace(runID)
	run, err := s.repo.GetRun(ctx, sp.UserID, rid)
	if errors.Is(err, apperr.ErrNotFound) {
		return Run{}, ErrRunNotFound
	}
	if err != nil {
		return Run{}, err
	}
	if _, err := s.repo.GetConv(ctx, sp.UserID, sp.SpaceID, run.ConversationID); err != nil {
		return Run{}, ErrRunNotFound
	}
	if run.Status == RunCancelled {
		return run, nil
	}
	if run.Status.IsTerminal() {
		return Run{}, ErrInvalidRunState
	}

	if doneCh, active := s.runs.Cancel(run.ID, sp.UserID, sp.SpaceID); active {
		select {
		case <-doneCh:
		case <-ctx.Done():
			return Run{}, ctx.Err()
		}
		return s.repo.GetRun(ctx, sp.UserID, run.ID)
	}
	return s.cancelInactiveRun(ctx, sp, run.ID)
}

func (s *Service) cancelInactiveRun(ctx context.Context, sp SpaceInfo, runID string) (Run, error) {
	now := s.clock.Now().UTC()
	var updated Run
	err := s.runTx(ctx, func(txCtx context.Context) error {
		cur, err := s.repo.LockRunForUpdate(txCtx, sp.UserID, runID)
		if errors.Is(err, apperr.ErrNotFound) {
			return ErrRunNotFound
		}
		if err != nil {
			return err
		}
		if cur.Status == RunCancelled {
			updated = cur
			return nil
		}
		if cur.Status.IsTerminal() {
			return ErrInvalidRunState
		}
		prev := cur.Status
		cur.Status = RunCancelled
		cur.WaitingKind = nil
		cur.WaitingSince = nil
		cur.WaitingDeadline = nil
		cur.TerminalCode = "USER_CANCELLED"
		cur.UpdatedAt = now
		cur.FinishedAt = &now
		if err := s.repo.UpdateRun(txCtx, cur); err != nil {
			return err
		}
		if prev == RunWaitingApproval {
			if err := s.repo.ExpireRunPending(txCtx, cur.ID, now); err != nil {
				return err
			}
		}
		if err := s.repo.ClearActiveRun(txCtx, cur.ConversationID, cur.ID, nil, nil, now); err != nil {
			return err
		}
		if err := s.repo.InsertTransition(txCtx, RunTransition{
			ID:         cognorautil.NewPrefixedID("tr"),
			RunID:      cur.ID,
			FromStatus: string(prev),
			ToStatus:   string(RunCancelled),
			EventType:  "USER_CANCEL",
			ActorType:  "USER",
			ActorID:    sp.UserPublicID,
			ReasonCode: "USER_CANCELLED",
			CreatedAt:  now,
		}); err != nil {
			return err
		}
		updated = cur
		return nil
	})
	if err == nil {
		s.runs.Evict(runID)
		s.invalidateConvCtx(ctx, updated.ConversationID)
	}
	return updated, err
}

func (s *Service) lookupIdempotent(
	ctx context.Context,
	sp SpaceInfo,
	convID, clientMsgID, reqID string,
) (*StreamHandle, bool, error) {
	run, err := s.repo.FindByClientMsg(ctx, convID, clientMsgID)
	if errors.Is(err, apperr.ErrNotFound) && reqID != "" {
		run, err = s.repo.FindByOriginReq(ctx, reqID)
		if err == nil && run.ConversationID != convID {
			return nil, false, nil
		}
	}
	if errors.Is(err, apperr.ErrNotFound) {
		return nil, false, nil
	}
	if err != nil {
		return nil, false, err
	}
	if run.UserID != sp.UserID {
		return nil, false, ErrConvNotFound
	}
	if _, cErr := s.repo.GetConv(ctx, sp.UserID, sp.SpaceID, convID); cErr != nil {
		if errors.Is(cErr, apperr.ErrNotFound) {
			return nil, false, ErrConvNotFound
		}
		return nil, false, cErr
	}
	if stream, ok := s.runs.Lookup(run.ID, sp.UserID, sp.SpaceID); ok {
		return liveHandle(run.ID, run.ConversationID, requestIDOf(run), stream, 0), true, nil
	}
	h, err := s.buildDBReplayHandle(ctx, sp.UserID, run)
	return h, err == nil, err
}

func validateMsgInput(ctx context.Context, rawContent, rawClientID, rawReqID string) (string, string, string, error) {
	content := strings.TrimSpace(rawContent)
	if content == "" || utf8.RuneCountInString(content) > MaxMsgRunes {
		return "", "", "", apperr.Invalid("消息内容不能为空且不能超过 16000 个字符")
	}
	clientID := strings.TrimSpace(rawClientID)
	if clientID == "" || utf8.RuneCountInString(clientID) > MaxClientIDRunes {
		return "", "", "", apperr.Invalid("clientMessageId 不能为空且不能超过 128 个字符")
	}
	reqID := strings.TrimSpace(rawReqID)
	if reqID == "" {
		reqID = cognorautil.RequestIDFrom(ctx)
	}
	if reqID == "" {
		reqID = cognorautil.NewPrefixedID("req")
	}
	return content, clientID, reqID, nil
}

func requestIDOf(run Run) string {
	if run.LastRequestID != nil && *run.LastRequestID != "" {
		return *run.LastRequestID
	}
	return run.OriginRequestID
}
