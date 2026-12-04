package assistant

import (
	"context"
	"encoding/json"
	"errors"
	"strconv"
	"strings"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/security"
)

type turnPlan struct {
	Space           SpaceInfo
	Conv            Conversation
	Run             Run
	TurnID          string
	UserMsgID       string
	RequestID       string
	TurnMode        ai.TurnMode
	UserInput       string
	InputPrompt     string
	AllowedTools    []string
	ApprovalOutcome *ai.ApprovalOutcome
}

type turnExecState struct {
	startedAt      time.Time
	firstTokenAt   time.Time
	reply          strings.Builder
	model          string
	inputTokens    uint64
	outputTokens   uint64
	cacheHitTokens uint64
	hasTokens      bool
	pauseKind      WaitingKind
	pauseRaw       string
	streamErrCode  string
	streamErrMsg   string
	openTools      map[string]openToolRec
	tools          []ToolInvocation
}

type openToolRec struct {
	startedAt time.Time
	argsJSON  json.RawMessage
	argsHash  string
}

func (s *Service) startPreparedTurn(parentCtx context.Context, plan turnPlan) (*StreamHandle, error) {
	summary, recent, ctxErr := s.loadConvCtx(parentCtx, plan.Space, plan.Conv, plan.UserMsgID, plan.UserInput)
	if ctxErr != nil {
		s.cleanupFailedStart(plan, apperr.CodeInternal)
		return nil, ctxErr
	}
	meta := runMeta{
		RunID:     plan.Run.ID,
		ConvID:    plan.Conv.ID,
		RequestID: plan.RequestID,
		UserID:    plan.Space.UserID,
		SpaceID:   plan.Space.SpaceID,
	}
	stream, err := s.runs.Start(parentCtx, meta, func(
		runCtx context.Context,
		st *RunStream,
		isCancelled func() bool,
		isShutdown func() bool,
	) {
		s.executeTurnWorker(runCtx, plan, summary, recent, st, isCancelled, isShutdown)
	})
	if err != nil {
		s.cleanupFailedStart(plan, apperr.CodeRunConflict)
		return nil, err
	}
	return liveHandle(plan.Run.ID, plan.Conv.ID, plan.RequestID, stream, 0), nil
}

func (s *Service) cleanupFailedStart(plan turnPlan, errCode int) {
	dbCtx, cancel := context.WithTimeout(context.Background(), s.cfg.DBCommitTimeout)
	defer cancel()
	now := s.clock.Now().UTC()
	_ = s.runTx(dbCtx, func(txCtx context.Context) error {
		run := plan.Run
		run.Status = RunFailed
		run.ErrorCode = strconv.Itoa(errCode)
		run.UpdatedAt = now
		run.FinishedAt = &now
		if err := s.repo.UpdateRun(txCtx, run); err != nil {
			return err
		}
		if err := s.repo.FinishRunTurn(txCtx, plan.TurnID, "FAILED", &run.StateVersion, now); err != nil {
			return err
		}
		return s.repo.ClearActiveRun(txCtx, plan.Conv.ID, run.ID, nil, nil, now)
	})
	s.invalidateConvCtx(dbCtx, plan.Conv.ID)
}

func (s *Service) executeTurnWorker(
	runCtx context.Context,
	plan turnPlan,
	summary string,
	recent []ai.ChatMessage,
	stream *RunStream,
	isCancelled func() bool,
	isShutdown func() bool,
) {
	st := &turnExecState{
		startedAt: s.clock.Now().UTC(),
		openTools: make(map[string]openToolRec),
	}
	stream.Publish(StreamEvent{Event: eventStart})

	flusherTG := cognorautil.NewTaskGroup(s.logger)
	coalescer := newDeltaCoalescer(stream, s.cfg.MergeInterval, flusherTG)
	aiErr := s.callExecuteTurn(runCtx, plan, summary, recent, stream, coalescer, st)
	coalescer.Stop()

	if isShutdown() {
		s.commitInterrupted(plan, st, stream)
		return
	}
	if isCancelled() || errors.Is(aiErr, context.Canceled) {
		s.commitCancelled(plan, st, stream)
		return
	}
	if aiErr != nil || st.streamErrCode != "" {
		s.commitFailed(plan, st, stream, aiErr)
		return
	}
	if st.pauseKind == WaitingInput {
		s.commitWaitingInput(plan, st, stream)
		return
	}
	if st.pauseKind == WaitingApproval {
		s.commitWaitingApproval(plan, st, stream)
		return
	}
	s.commitCompleted(plan, st, stream)
}

func (s *Service) callExecuteTurn(
	runCtx context.Context,
	plan turnPlan,
	summary string,
	recent []ai.ChatMessage,
	stream *RunStream,
	coalescer *deltaCoalescer,
	st *turnExecState,
) error {
	if s.ai == nil {
		return apperr.UpstreamDown("AI 服务未配置", nil)
	}
	authCtx := ai.WithCallAuth(runCtx, ai.CallAuth{
		UserID:         plan.Space.UserPublicID,
		SpaceID:        plan.Space.SpacePublicID,
		ConversationID: plan.Conv.ID,
		RunID:          plan.Run.ID,
		Scope:          security.ScopeAssistantTurn,
		AllowedTools:   plan.AllowedTools,
	})
	req := ai.ExecuteTurnReq{
		RequestID:          plan.RequestID,
		ConversationID:     plan.Conv.ID,
		RunID:              plan.Run.ID,
		TurnMode:           plan.TurnMode,
		Space:              toAISpaceContext(plan.Space),
		Summary:            summary,
		RecentMessages:     recent,
		UserInput:          plan.UserInput,
		PendingInputPrompt: plan.InputPrompt,
		ApprovalOutcome:    plan.ApprovalOutcome,
	}
	return s.ai.ExecuteTurn(authCtx, req, func(ev ai.HarnessEvent) error {
		return s.handleHarnessEvent(plan, stream, coalescer, st, ev)
	})
}

func (s *Service) handleHarnessEvent(
	plan turnPlan,
	stream *RunStream,
	coalescer *deltaCoalescer,
	st *turnExecState,
	ev ai.HarnessEvent,
) error {
	st.captureUsage(ev)
	switch ev.Event {
	case eventDelta:
		if ev.Delta != "" && st.firstTokenAt.IsZero() {
			st.firstTokenAt = s.clock.Now().UTC()
		}
		st.reply.WriteString(ev.Delta)
		coalescer.Add(ev.Field, ev.Delta)
	case eventStage:
		coalescer.Flush()
		stream.Publish(StreamEvent{Event: eventStage, Stage: ev.Stage})
	case eventToolCall:
		coalescer.Flush()
		st.recordToolCall(ev.Field, ev.ResultJSON, s.clock.Now().UTC())
		stream.Publish(StreamEvent{Event: eventToolCall, Field: ev.Field, Result: safeJSON(ev.ResultJSON)})
	case eventToolResult:
		coalescer.Flush()
		st.recordToolResult(plan.Run.ID, ev.Field, ev.ResultJSON, s.clock.Now().UTC())
		stream.Publish(StreamEvent{Event: eventToolResult, Field: ev.Field, Result: safeJSON(ev.ResultJSON)})
	case eventInputRequired:
		coalescer.Flush()
		st.pauseKind = WaitingKind(strings.ToUpper(strings.TrimSpace(ev.Field)))
		st.pauseRaw = ev.ResultJSON
	case eventFinal:
		coalescer.Flush()
		st.applyFinalJSON(ev.ResultJSON)
	case eventCancelled:
		return context.Canceled
	case eventError:
		coalescer.Flush()
		st.streamErrCode = ev.ErrorCode
		st.streamErrMsg = ev.ErrorMessage
		if st.streamErrCode == "" {
			st.streamErrCode = "5020"
		}
	}
	return nil
}
