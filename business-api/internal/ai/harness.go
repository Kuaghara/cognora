package ai

import (
	"context"
	"errors"
	"io"

	cognorav1 "github.com/Kuaghara/cognora/api/proto/gen/go/cognora/v1"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
)

// ExecuteTurn 发起无状态助学流式执行，内部强制 context.WithCancel + defer cancel() 防止流泄漏。
func (c *Client) ExecuteTurn(
	ctx context.Context,
	req ExecuteTurnReq,
	onEvent func(HarnessEvent) error,
) error {
	if !req.TurnMode.Valid() {
		return apperr.Invalid("invalid execute turn mode")
	}
	streamCtx, cancel := context.WithCancel(ctx)
	defer cancel()

	pbReq := toExecuteTurnPB(req)
	stream, err := c.harness.ExecuteTurn(streamCtx, pbReq)
	if err != nil {
		return mapRPCError(err)
	}
	return consumeHarnessStream(stream, onEvent)
}

// InterpretReport 流式生成 7 天周报 AI 解读。
func (c *Client) InterpretReport(
	ctx context.Context,
	reqID, reportJSON string,
	onEvent func(HarnessEvent) error,
) error {
	streamCtx, cancel := context.WithCancel(ctx)
	defer cancel()

	stream, err := c.harness.InterpretReport(streamCtx, &cognorav1.InterpretReportRequest{
		RequestId:  reqID,
		ReportJson: reportJSON,
	})
	if err != nil {
		return mapRPCError(err)
	}
	return consumeHarnessStream(stream, onEvent)
}

// QuickReaderChat 发起彻底无状态的阅读器快捷问答流。
func (c *Client) QuickReaderChat(
	ctx context.Context,
	req QuickReaderReq,
	onEvent func(HarnessEvent) error,
) error {
	streamCtx, cancel := context.WithCancel(ctx)
	defer cancel()

	history := make([]*cognorav1.ChatMessage, 0, len(req.HistoryMessages))
	for _, msg := range req.HistoryMessages {
		history = append(history, &cognorav1.ChatMessage{Role: msg.Role, Content: msg.Content})
	}
	stream, err := c.harness.QuickReaderChat(streamCtx, &cognorav1.QuickReaderChatRequest{
		RequestId:       req.RequestID,
		MaterialId:      req.MaterialID,
		MaterialTitle:   req.MaterialTitle,
		SelectedText:    req.SelectedText,
		ContextBefore:   req.ContextBefore,
		ContextAfter:    req.ContextAfter,
		Action:          req.Action,
		Question:        req.Question,
		HistoryMessages: history,
	})
	if err != nil {
		return mapRPCError(err)
	}
	return consumeHarnessStream(stream, onEvent)
}

// GenerateRecommendations 调用无状态推荐题生成 RPC。
func (c *Client) GenerateRecommendations(
	ctx context.Context,
	req RecommendReq,
) (RecommendResp, error) {
	resp, err := c.harness.GenerateRecommendations(ctx, &cognorav1.GenerateRecommendationsRequest{
		RequestId:     req.RequestID,
		KnowledgeTags: req.KnowledgeTags,
		Count:         req.Count,
		Source:        req.Source,
	})
	if err != nil {
		return RecommendResp{}, mapRPCError(err)
	}
	items := make([]RecommendItem, 0, len(resp.GetItems()))
	for _, it := range resp.GetItems() {
		items = append(items, RecommendItem{
			Question:      it.GetQuestion(),
			AnswerText:    it.GetAnswerText(),
			KnowledgeTags: it.GetKnowledgeTags(),
			Reason:        it.GetReason(),
			Priority:      it.GetPriority(),
		})
	}
	return RecommendResp{
		RequestID: resp.GetRequestId(),
		Items:     items,
		Source:    resp.GetSource(),
		Model:     resp.GetModel(),
	}, nil
}

// CorrectText 调用错题 OCR 题干纠错 RPC。
func (c *Client) CorrectText(ctx context.Context, req CorrectTextReq) (CorrectTextResp, error) {
	resp, err := c.harness.CorrectText(ctx, &cognorav1.CorrectTextRequest{
		RequestId:      req.RequestID,
		RawText:        req.RawText,
		SourceRecordId: req.SourceRecordID,
		TextKind:       toTextKindPB(req.TextKind),
	})
	if err != nil {
		return CorrectTextResp{}, mapRPCError(err)
	}
	items := make([]TextCorrection, 0, len(resp.GetCorrections()))
	for _, it := range resp.GetCorrections() {
		items = append(items, TextCorrection{
			From: it.GetFrom(),
			To:   it.GetTo(),
			Type: it.GetType().String(),
		})
	}
	return CorrectTextResp{
		RawText:           resp.GetRawText(),
		CorrectedText:     resp.GetCorrectedText(),
		Corrections:       items,
		Confidence:        resp.GetConfidence(),
		Source:            resp.GetSource().String(),
		NeedsConfirmation: resp.GetNeedsConfirmation(),
	}, nil
}

type harnessReceiver interface {
	Recv() (*cognorav1.HarnessEvent, error)
}

func consumeHarnessStream(stream harnessReceiver, onEvent func(HarnessEvent) error) error {
	for {
		ev, err := stream.Recv()
		if errors.Is(err, io.EOF) {
			return nil
		}
		if err != nil {
			return mapRPCError(err)
		}
		if onEvent != nil {
			if cbErr := onEvent(fromHarnessPB(ev)); cbErr != nil {
				return cbErr
			}
		}
	}
}

func toExecuteTurnPB(req ExecuteTurnReq) *cognorav1.ExecuteTurnRequest {
	msgs := make([]*cognorav1.ChatMessage, 0, len(req.RecentMessages))
	for _, m := range req.RecentMessages {
		msgs = append(msgs, &cognorav1.ChatMessage{Role: m.Role, Content: m.Content})
	}
	out := &cognorav1.ExecuteTurnRequest{
		RequestId:      req.RequestID,
		ConversationId: req.ConversationID,
		RunId:          req.RunID,
		TurnMode:       toTurnModePB(req.TurnMode),
		SpaceContext: &cognorav1.SpaceContext{
			PublicId:      req.Space.PublicID,
			TemplateType:  req.Space.TemplateType,
			DisplayName:   req.Space.DisplayName,
			AssistantName: req.Space.AssistantName,
			AssistantBio:  req.Space.AssistantBio,
			TargetDate:    req.Space.TargetDate,
			Goal:          req.Space.Goal,
		},
		Summary:            req.Summary,
		RecentMessages:     msgs,
		UserInput:          req.UserInput,
		PendingInputPrompt: req.PendingInputPrompt,
	}
	if req.ApprovalOutcome != nil {
		out.ApprovalOutcome = &cognorav1.ApprovalOutcome{
			SequenceNo:  req.ApprovalOutcome.SequenceNo,
			ToolName:    req.ApprovalOutcome.ToolName,
			Decision:    toDecisionPB(req.ApprovalOutcome.Decision),
			ResultJson:  req.ApprovalOutcome.ResultJSON,
			PreviewJson: req.ApprovalOutcome.PreviewJSON,
		}
	}
	return out
}

func toTurnModePB(mode TurnMode) cognorav1.TurnMode {
	switch mode {
	case TurnNewMessage:
		return cognorav1.TurnMode_TURN_MODE_NEW_MESSAGE
	case TurnResumeInput:
		return cognorav1.TurnMode_TURN_MODE_RESUME_INPUT
	case TurnApprovalSummary:
		return cognorav1.TurnMode_TURN_MODE_APPROVAL_SUMMARY
	default:
		return cognorav1.TurnMode_TURN_MODE_UNSPECIFIED
	}
}

func toDecisionPB(d ApprovalDecision) cognorav1.ApprovalDecision {
	switch d {
	case DecisionApproved:
		return cognorav1.ApprovalDecision_APPROVAL_DECISION_APPROVED
	case DecisionRejected:
		return cognorav1.ApprovalDecision_APPROVAL_DECISION_REJECTED
	default:
		return cognorav1.ApprovalDecision_APPROVAL_DECISION_UNSPECIFIED
	}
}

func toTextKindPB(kind string) cognorav1.TextKind {
	switch kind {
	case "QUESTION":
		return cognorav1.TextKind_TEXT_KIND_QUESTION
	case "ANSWER":
		return cognorav1.TextKind_TEXT_KIND_ANSWER
	case "NOTE":
		return cognorav1.TextKind_TEXT_KIND_NOTE
	default:
		return cognorav1.TextKind_TEXT_KIND_UNSPECIFIED
	}
}

func fromHarnessPB(ev *cognorav1.HarnessEvent) HarnessEvent {
	return HarnessEvent{
		Event:          ev.GetEvent(),
		RequestID:      ev.GetRequestId(),
		RunID:          ev.GetRunId(),
		Stage:          ev.GetStage(),
		Field:          ev.GetField(),
		Delta:          ev.GetDelta(),
		Seq:            ev.GetSeq(),
		ErrorCode:      ev.GetErrorCode(),
		ErrorMessage:   ev.GetErrorMessage(),
		ResultJSON:     ev.GetResultJson(),
		ResourceID:     ev.GetResourceId(),
		StateVersion:   ev.GetStateVersion(),
		InputTokens:    ev.GetInputTokens(),
		OutputTokens:   ev.GetOutputTokens(),
		CacheHitTokens: ev.GetCacheHitTokens(),
	}
}
