package assistant

import (
	"context"
	"log/slog"
	"strconv"
	"strings"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

func (s *Service) commitCompleted(plan turnPlan, st *turnExecState, stream *RunStream) {
	now := s.clock.Now().UTC()
	reply := strings.TrimSpace(st.reply.String())
	msgID := cognorautil.NewPrefixedID("msg")
	autoTitle := autoTitleIfNeeded(plan.Conv.Title, plan.UserInput)
	run := plan.Run
	st.fillMetrics(&run, now)
	run.Status = RunCompleted
	run.WaitingKind = nil
	run.WaitingSince = nil
	run.WaitingDeadline = nil
	run.TerminalCode = "COMPLETED"
	run.UpdatedAt = now
	run.FinishedAt = &now

	dbCtx, cancel := context.WithTimeout(context.Background(), s.cfg.DBCommitTimeout)
	defer cancel()
	err := s.runTx(dbCtx, func(txCtx context.Context) error {
		if err := s.repo.InsertMessage(txCtx, Message{
			ID:             msgID,
			ConversationID: plan.Conv.ID,
			UserID:         plan.Space.UserID,
			Role:           "assistant",
			Content:        reply,
			RunID:          &run.ID,
			CreatedAt:      now,
		}); err != nil {
			return err
		}
		if err := s.repo.InsertToolBatch(txCtx, st.tools); err != nil {
			return err
		}
		if err := s.repo.UpdateRun(txCtx, run); err != nil {
			return err
		}
		if err := s.repo.FinishRunTurn(txCtx, plan.TurnID, "COMPLETED", &run.StateVersion, now); err != nil {
			return err
		}
		if err := s.repo.ClearActiveRun(txCtx, plan.Conv.ID, run.ID, &now, autoTitle, now); err != nil {
			return err
		}
		return s.repo.InsertTransition(txCtx, RunTransition{
			ID:         cognorautil.NewPrefixedID("tr"),
			RunID:      run.ID,
			FromStatus: string(RunRunning),
			ToStatus:   string(RunCompleted),
			EventType:  "RUN_COMPLETED",
			ActorType:  "SYSTEM",
			ActorID:    plan.Space.UserPublicID,
			CreatedAt:  now,
		})
	})
	if err != nil {
		// 严格遵守先落库后推 done：写库失败严禁发 final/done，兜底释放活跃锁并发 error 终态。
		s.logger.Error("commit completed run failed", slog.String("run_id", run.ID), slog.Any("err", err))
		s.cleanupFailedStart(plan, apperr.CodeInternal)
		stream.Publish(StreamEvent{
			Event:     eventError,
			ErrorCode: strconv.Itoa(apperr.CodeInternal),
			Message:   "对话结果持久化失败，请重试",
		})
		return
	}

	s.invalidateConvCtx(dbCtx, plan.Conv.ID)
	finalTitle := plan.Conv.Title
	if autoTitle != nil {
		finalTitle = *autoTitle
	}
	resJSON, _ := marshalCanonical(map[string]any{
		"reply":          reply,
		"content":        reply,
		"messageId":      msgID,
		"conversationId": plan.Conv.ID,
		"runId":          run.ID,
		"model":          run.Model,
		"turnMode":       string(plan.TurnMode),
		"title":          finalTitle,
	})
	stream.Publish(StreamEvent{Event: eventFinal, Result: resJSON})
	stream.Publish(StreamEvent{Event: eventDone})
}

func (s *Service) commitWaitingInput(plan turnPlan, st *turnExecState, stream *RunStream) {
	now := s.clock.Now().UTC()
	prompt, reason := parseInputPause(st.pauseRaw)
	deadline := now.Add(s.cfg.WaitingInputTTL)
	cpJSON, _ := marshalCanonical(map[string]any{"kind": "INPUT", "prompt": prompt, "reason": reason})

	wk := WaitingInput
	run := plan.Run
	st.fillMetrics(&run, now)
	run.Status = RunWaitingInput
	run.StateVersion++
	run.CheckpointJSON = cpJSON
	run.WaitingKind = &wk
	run.WaitingSince = &now
	run.WaitingDeadline = &deadline
	run.UpdatedAt = now

	dbCtx, cancel := context.WithTimeout(context.Background(), s.cfg.DBCommitTimeout)
	defer cancel()
	err := s.runTx(dbCtx, func(txCtx context.Context) error {
		if err := s.repo.InsertToolBatch(txCtx, st.tools); err != nil {
			return err
		}
		if err := s.repo.UpdateRun(txCtx, run); err != nil {
			return err
		}
		if err := s.repo.FinishRunTurn(txCtx, plan.TurnID, "WAITING_INPUT", &run.StateVersion, now); err != nil {
			return err
		}
		return s.repo.InsertTransition(txCtx, RunTransition{
			ID:         cognorautil.NewPrefixedID("tr"),
			RunID:      run.ID,
			FromStatus: string(RunRunning),
			ToStatus:   string(RunWaitingInput),
			EventType:  "WAITING_INPUT",
			ActorType:  "SYSTEM",
			ActorID:    plan.Space.UserPublicID,
			CreatedAt:  now,
		})
	})
	if err != nil {
		s.logger.Error("commit waiting input failed", slog.String("run_id", run.ID), slog.Any("err", err))
		s.cleanupFailedStart(plan, apperr.CodeInternal)
		stream.Publish(StreamEvent{
			Event:     eventError,
			ErrorCode: strconv.Itoa(apperr.CodeInternal),
			Message:   "保存追问状态失败，请重试",
		})
		return
	}
	resJSON := buildInputPauseJSON(run.ID, prompt, reason, &deadline)
	stream.Publish(StreamEvent{Event: eventInputRequired, Field: string(WaitingInput), Result: resJSON})
}

func (s *Service) commitWaitingApproval(plan turnPlan, st *turnExecState, stream *RunStream) {
	now := s.clock.Now().UTC()
	pa, buildErr := s.buildPendingFromPause(plan, st.pauseRaw, now)
	if buildErr != nil {
		s.commitFailed(plan, st, stream, buildErr)
		return
	}

	wk := WaitingApproval
	run := plan.Run
	st.fillMetrics(&run, now)
	run.Status = RunWaitingApproval
	run.StateVersion++
	run.WaitingKind = &wk
	run.WaitingSince = &now
	run.WaitingDeadline = &pa.ExpiresAt
	run.UpdatedAt = now

	dbCtx, cancel := context.WithTimeout(context.Background(), s.cfg.DBCommitTimeout)
	defer cancel()
	err := s.runTx(dbCtx, func(txCtx context.Context) error {
		seqNo, seqErr := s.repo.NextPendingSeq(txCtx, run.ID)
		if seqErr != nil {
			return seqErr
		}
		pa.SequenceNo = seqNo
		if err := s.repo.InsertPending(txCtx, pa); err != nil {
			return err
		}
		if err := s.repo.InsertToolBatch(txCtx, st.tools); err != nil {
			return err
		}
		if err := s.repo.UpdateRun(txCtx, run); err != nil {
			return err
		}
		if err := s.repo.FinishRunTurn(txCtx, plan.TurnID, "WAITING_APPROVAL", &run.StateVersion, now); err != nil {
			return err
		}
		return s.repo.InsertTransition(txCtx, RunTransition{
			ID:         cognorautil.NewPrefixedID("tr"),
			RunID:      run.ID,
			FromStatus: string(RunRunning),
			ToStatus:   string(RunWaitingApproval),
			EventType:  "WAITING_APPROVAL",
			ActorType:  "SYSTEM",
			ActorID:    plan.Space.UserPublicID,
			CreatedAt:  now,
		})
	})
	if err != nil {
		s.logger.Error("commit waiting approval failed", slog.String("run_id", run.ID), slog.Any("err", err))
		s.cleanupFailedStart(plan, apperr.CodeInternal)
		stream.Publish(StreamEvent{
			Event:     eventError,
			ErrorCode: strconv.Itoa(apperr.CodeInternal),
			Message:   "保存待审批操作失败，请重试",
		})
		return
	}
	resJSON := buildApprovalPauseJSON(pa)
	stream.Publish(StreamEvent{Event: eventInputRequired, Field: string(WaitingApproval), Result: resJSON})
}

func (s *Service) commitCancelled(plan turnPlan, st *turnExecState, stream *RunStream) {
	s.commitAbortTerminal(plan, st, RunCancelled, "USER_CANCELLED", "USER_CANCEL", "", func() {
		stream.Publish(StreamEvent{Event: eventCancelled, Message: "已停止生成"})
	})
}

func (s *Service) commitInterrupted(plan turnPlan, st *turnExecState, stream *RunStream) {
	s.commitAbortTerminal(plan, st, RunInterrupted, "SERVER_SHUTDOWN", "SERVER_SHUTDOWN", "5023", func() {
		stream.Publish(StreamEvent{Event: eventError, ErrorCode: "5023", Message: "服务正在重启，本次生成已中断"})
	})
}

func (s *Service) commitFailed(plan turnPlan, st *turnExecState, stream *RunStream, aiErr error) {
	code := st.streamErrCode
	msg := st.streamErrMsg
	if code == "" {
		code = mapErrCode(aiErr)
	}
	if msg == "" {
		msg = "AI 服务暂时不可用，请稍后重试"
	}
	s.commitAbortTerminal(plan, st, RunFailed, "RUN_FAILED", "RUN_FAILED", code, func() {
		stream.Publish(StreamEvent{Event: eventError, ErrorCode: code, Message: msg})
	})
}

func (s *Service) commitAbortTerminal(
	plan turnPlan,
	st *turnExecState,
	target RunStatus,
	termCode, eventType, errCode string,
	emitFn func(),
) {
	now := s.clock.Now().UTC()
	run := plan.Run
	st.fillMetrics(&run, now)
	run.Status = target
	run.WaitingKind = nil
	run.WaitingSince = nil
	run.WaitingDeadline = nil
	run.TerminalCode = termCode
	run.ErrorCode = errCode
	run.UpdatedAt = now
	run.FinishedAt = &now

	dbCtx, cancel := context.WithTimeout(context.Background(), s.cfg.DBCommitTimeout)
	defer cancel()
	if err := s.runTx(dbCtx, func(txCtx context.Context) error {
		if err := s.repo.InsertToolBatch(txCtx, st.tools); err != nil {
			return err
		}
		if err := s.repo.UpdateRun(txCtx, run); err != nil {
			return err
		}
		if err := s.repo.FinishRunTurn(txCtx, plan.TurnID, string(target), &run.StateVersion, now); err != nil {
			return err
		}
		if err := s.repo.ClearActiveRun(txCtx, plan.Conv.ID, run.ID, nil, nil, now); err != nil {
			return err
		}
		return s.repo.InsertTransition(txCtx, RunTransition{
			ID:         cognorautil.NewPrefixedID("tr"),
			RunID:      run.ID,
			FromStatus: string(RunRunning),
			ToStatus:   string(target),
			EventType:  eventType,
			ActorType:  "SYSTEM",
			ActorID:    plan.Space.UserPublicID,
			ReasonCode: termCode,
			CreatedAt:  now,
		})
	}); err != nil {
		s.logger.Error("commit abort terminal failed", slog.String("run_id", run.ID), slog.Any("err", err))
	}
	s.invalidateConvCtx(dbCtx, plan.Conv.ID)
	emitFn()
}
