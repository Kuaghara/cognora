package assistant

import (
	"context"
	"errors"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

func (s *Service) prepareSendTx(
	ctx context.Context,
	sp SpaceInfo,
	convID, content, clientMsgID, reqID string,
	expectVer *uint64,
) (turnPlan, error, error) {
	var (
		plan       turnPlan
		expiredErr error
	)
	now := s.clock.Now().UTC()
	txErr := s.runTx(ctx, func(txCtx context.Context) error {
		conv, err := s.repo.LockConvForUpdate(txCtx, sp.UserID, sp.SpaceID, convID)
		if errors.Is(err, apperr.ErrNotFound) {
			return ErrConvNotFound
		}
		if err != nil {
			return err
		}
		if conv.ActiveRunID != nil && *conv.ActiveRunID != "" {
			return s.resumeActiveInTx(
				txCtx, sp, conv, content, clientMsgID, reqID, expectVer, now, &plan, &expiredErr,
			)
		}
		return s.startNewInTx(txCtx, sp, conv, content, clientMsgID, reqID, now, &plan)
	})
	return plan, expiredErr, txErr
}

func (s *Service) prepareResumeTx(
	ctx context.Context,
	sp SpaceInfo,
	convID, runID, content, clientMsgID, reqID string,
	expectVer *uint64,
) (turnPlan, error, error) {
	var (
		plan       turnPlan
		expiredErr error
	)
	now := s.clock.Now().UTC()
	txErr := s.runTx(ctx, func(txCtx context.Context) error {
		conv, err := s.repo.LockConvForUpdate(txCtx, sp.UserID, sp.SpaceID, convID)
		if errors.Is(err, apperr.ErrNotFound) {
			return ErrConvNotFound
		}
		if err != nil {
			return err
		}
		if conv.ActiveRunID == nil || *conv.ActiveRunID != runID {
			return ErrInvalidRunState
		}
		return s.resumeActiveInTx(
			txCtx, sp, conv, content, clientMsgID, reqID, expectVer, now, &plan, &expiredErr,
		)
	})
	return plan, expiredErr, txErr
}

func (s *Service) startNewInTx(
	txCtx context.Context,
	sp SpaceInfo,
	conv Conversation,
	content, clientMsgID, reqID string,
	now time.Time,
	out *turnPlan,
) error {
	runID := cognorautil.NewPrefixedID("run")
	turnID := cognorautil.NewPrefixedID("turn")
	msgID := cognorautil.NewPrefixedID("msg")
	cidCopy := clientMsgID
	reqCopy := reqID
	run := Run{
		ID:              runID,
		ConversationID:  conv.ID,
		UserID:          sp.UserID,
		OriginRequestID: reqID,
		LastRequestID:   &reqCopy,
		ClientMessageID: &cidCopy,
		Status:          RunRunning,
		StateVersion:    1,
		CreatedAt:       now,
		UpdatedAt:       now,
	}
	if err := s.repo.CreateRun(txCtx, run); err != nil {
		return err
	}
	if err := s.repo.InsertMessage(txCtx, Message{
		ID:             msgID,
		ConversationID: conv.ID,
		UserID:         sp.UserID,
		Role:           "user",
		Content:        content,
		RunID:          &runID,
		CreatedAt:      now,
	}); err != nil {
		return err
	}
	if err := s.repo.UpdateConvRun(txCtx, conv.ID, &runID, &runID, &now, nil, now); err != nil {
		return err
	}
	if err := s.repo.InsertRunTurn(txCtx, RunTurn{
		ID:                 turnID,
		RunID:              runID,
		RequestID:          reqID,
		ClientMessageID:    &cidCopy,
		InputKind:          string(ai.TurnNewMessage),
		StateVersionBefore: 0,
		Status:             "RUNNING",
		StartedAt:          now,
	}); err != nil {
		return err
	}
	if err := s.repo.InsertTransition(txCtx, RunTransition{
		ID:        cognorautil.NewPrefixedID("tr"),
		RunID:     runID,
		ToStatus:  string(RunRunning),
		EventType: "RUN_STARTED",
		ActorType: "USER",
		ActorID:   sp.UserPublicID,
		CreatedAt: now,
	}); err != nil {
		return err
	}
	*out = turnPlan{
		Space:        sp,
		Conv:         conv,
		Run:          run,
		TurnID:       turnID,
		UserMsgID:    msgID,
		RequestID:    reqID,
		TurnMode:     ai.TurnNewMessage,
		UserInput:    content,
		AllowedTools: append([]string(nil), AllowedReverseTools...),
	}
	return nil
}

func (s *Service) resumeActiveInTx(
	txCtx context.Context,
	sp SpaceInfo,
	conv Conversation,
	content, clientMsgID, reqID string,
	expectVer *uint64,
	now time.Time,
	out *turnPlan,
	expiredErr *error,
) error {
	run, err := s.repo.LockRunForUpdate(txCtx, sp.UserID, *conv.ActiveRunID)
	if errors.Is(err, apperr.ErrNotFound) {
		return ErrRunNotFound
	}
	if err != nil {
		return err
	}
	if run.Status == RunRunning || run.Status == RunRecovering {
		return ErrActiveRunConflict
	}
	if run.Status != RunWaitingInput {
		return ErrInvalidRunState
	}
	if run.WaitingDeadline != nil && now.After(*run.WaitingDeadline) {
		if err := s.expireWaitingRunTx(txCtx, run, sp.UserPublicID, now); err != nil {
			return err
		}
		out.Run.ID = run.ID
		*expiredErr = ErrInputExpired
		return nil
	}
	if expectVer != nil && *expectVer != run.StateVersion {
		return ErrInvalidRunState
	}

	prevVer := run.StateVersion
	prompt := extractInputPrompt(run.CheckpointJSON)
	reqCopy := reqID
	run.Status = RunRunning
	run.LastRequestID = &reqCopy
	run.StateVersion = prevVer + 1
	run.ResumeCount++
	run.WaitingKind = nil
	run.WaitingSince = nil
	run.WaitingDeadline = nil
	run.UpdatedAt = now
	turnID, msgID, err := s.persistResumeTx(txCtx, sp, conv.ID, run, prevVer, content, clientMsgID, reqID, now)
	if err != nil {
		return err
	}
	*out = turnPlan{
		Space:        sp,
		Conv:         conv,
		Run:          run,
		TurnID:       turnID,
		UserMsgID:    msgID,
		RequestID:    reqID,
		TurnMode:     ai.TurnResumeInput,
		UserInput:    content,
		InputPrompt:  prompt,
		AllowedTools: append([]string(nil), AllowedReverseTools...),
	}
	return nil
}

func (s *Service) persistResumeTx(
	txCtx context.Context,
	sp SpaceInfo,
	convID string,
	run Run,
	prevVer uint64,
	content, clientMsgID, reqID string,
	now time.Time,
) (string, string, error) {
	if err := s.repo.UpdateRun(txCtx, run); err != nil {
		return "", "", err
	}
	cidCopy := clientMsgID
	turnID := cognorautil.NewPrefixedID("turn")
	msgID := cognorautil.NewPrefixedID("msg")
	if err := s.repo.InsertMessage(txCtx, Message{
		ID: msgID, ConversationID: convID, UserID: sp.UserID,
		Role: "user", Content: content, RunID: &run.ID, CreatedAt: now,
	}); err != nil {
		return "", "", err
	}
	if err := s.repo.UpdateConvRun(txCtx, convID, &run.ID, &run.ID, &now, nil, now); err != nil {
		return "", "", err
	}
	if err := s.repo.InsertRunTurn(txCtx, RunTurn{
		ID: turnID, RunID: run.ID, RequestID: reqID, ClientMessageID: &cidCopy,
		InputKind: string(ai.TurnResumeInput), StateVersionBefore: prevVer,
		Status: "RUNNING", StartedAt: now,
	}); err != nil {
		return "", "", err
	}
	if err := s.repo.InsertTransition(txCtx, RunTransition{
		ID: cognorautil.NewPrefixedID("tr"), RunID: run.ID,
		FromStatus: string(RunWaitingInput), ToStatus: string(RunRunning),
		EventType: "INPUT_RESUMED", ActorType: "USER", ActorID: sp.UserPublicID, CreatedAt: now,
	}); err != nil {
		return "", "", err
	}
	return turnID, msgID, nil
}

func (s *Service) expireWaitingRunTx(txCtx context.Context, run Run, actorPublicID string, now time.Time) error {
	prev := run.Status
	run.Status = RunExpired
	run.WaitingKind = nil
	run.WaitingSince = nil
	run.WaitingDeadline = nil
	run.TerminalCode = "WAITING_EXPIRED"
	run.UpdatedAt = now
	run.FinishedAt = &now
	if err := s.repo.UpdateRun(txCtx, run); err != nil {
		return err
	}
	if prev == RunWaitingApproval {
		if err := s.repo.ExpireRunPending(txCtx, run.ID, now); err != nil {
			return err
		}
	}
	if err := s.repo.ClearActiveRun(txCtx, run.ConversationID, run.ID, nil, nil, now); err != nil {
		return err
	}
	return s.repo.InsertTransition(txCtx, RunTransition{
		ID:         cognorautil.NewPrefixedID("tr"),
		RunID:      run.ID,
		FromStatus: string(prev),
		ToStatus:   string(RunExpired),
		EventType:  "WAITING_EXPIRED",
		ActorType:  "SYSTEM",
		ActorID:    actorPublicID,
		ReasonCode: "WAITING_DEADLINE_EXCEEDED",
		CreatedAt:  now,
	})
}

func liveHandle(runID, convID, reqID string, stream *RunStream, afterSeq int64) *StreamHandle {
	return &StreamHandle{
		RunID:          runID,
		ConversationID: convID,
		RequestID:      reqID,
		ReplayOnly:     false,
		consume: func(ctx context.Context, onEvent func(StreamEvent) error) error {
			return stream.Subscribe(ctx, afterSeq, onEvent)
		},
	}
}
