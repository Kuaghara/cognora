package httptransport

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"log"
	"net/http"
	"strconv"
	"strings"
	"time"

	zhijianv1 "github.com/Kuaghara/complection/api/proto/gen/go/zhijian/v1"
	"github.com/Kuaghara/complection/business-api/internal/ai"
	"github.com/Kuaghara/complection/business-api/internal/approval"
	"github.com/Kuaghara/complection/business-api/internal/lease"
	"github.com/Kuaghara/complection/business-api/internal/space"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

// AssistantService is the ai-service AssistantHarnessService boundary used by
// the public HTTP transport.
type AssistantService interface {
	CreateConversation(
		ctx context.Context,
		requestID string,
		title string,
		lease *zhijianv1.RunLease,
	) (*zhijianv1.Conversation, error)
	ListConversations(
		ctx context.Context,
		requestID string,
		spaceID string,
		cursor string,
		limit int32,
		lease *zhijianv1.RunLease,
	) (*zhijianv1.ConversationPage, error)
	GetConversation(
		ctx context.Context,
		requestID string,
		conversationID string,
		lease *zhijianv1.RunLease,
	) (*zhijianv1.Conversation, error)
	GetMessages(
		ctx context.Context,
		requestID string,
		conversationID string,
		before string,
		limit int32,
		lease *zhijianv1.RunLease,
	) (*zhijianv1.ConversationMessagePage, error)
	RenameConversation(
		ctx context.Context,
		requestID string,
		conversationID string,
		title string,
		lease *zhijianv1.RunLease,
	) (*zhijianv1.Conversation, error)
	DeleteConversation(
		ctx context.Context,
		requestID string,
		conversationID string,
		lease *zhijianv1.RunLease,
	) (bool, error)
	ResolveTurn(
		ctx context.Context,
		request ai.ResolveTurnRequest,
	) (*zhijianv1.ResolveTurnResponse, error)
	Chat(
		ctx context.Context,
		request ai.ChatRequest,
	) (ai.HarnessEventStream, error)
	ResumeRun(
		ctx context.Context,
		request ai.ResumeRunRequest,
	) (ai.HarnessEventStream, error)
	QuickReaderChat(
		ctx context.Context,
		request ai.QuickReaderChatRequest,
	) (ai.HarnessEventStream, error)
	SaveQuickReaderConversation(
		ctx context.Context,
		request ai.SaveQuickReaderConversationRequest,
	) (*zhijianv1.Conversation, error)
	CorrectText(
		ctx context.Context,
		request ai.CorrectTextRequest,
	) (*zhijianv1.CorrectTextResponse, error)
}

type assistantConversationRequest struct {
	SpaceID string `json:"spaceId"`
	Title   string `json:"title"`
}

type assistantMessageRequest struct {
	Content         string `json:"content"`
	ClientMessageID string `json:"clientMessageId"`
}

type assistantApprovalRequest struct {
	Decision   string `json:"decision"`
	SequenceNo int32  `json:"sequenceNo"`
	Content    string `json:"content"`
}

type assistantPendingApprovalDTO struct {
	RunID      string   `json:"runId"`
	SequenceNo int32    `json:"sequenceNo"`
	ToolName   string   `json:"toolName"`
	Prompt     string   `json:"prompt"`
	Preview    any      `json:"preview"`
	ExpiresAt  string   `json:"expiresAt"`
	Actions    []string `json:"actions"`
}

type assistantConversationDTO struct {
	ID                    string                         `json:"id"`
	SpaceID               string                         `json:"spaceId"`
	Title                 string                         `json:"title"`
	State                 string                         `json:"state"`
	ActiveRunID           *string                        `json:"activeRunId"`
	LastRunID             string                         `json:"lastRunId"`
	LastMessageAt         string                         `json:"lastMessageAt"`
	CreatedAt             string                         `json:"createdAt"`
	UpdatedAt             string                         `json:"updatedAt"`
	PendingApproval       *assistantPendingApprovalDTO   `json:"pendingApproval,omitempty"`
	PendingInputPrompt    string                         `json:"pendingInputPrompt,omitempty"`
	PendingInputExpiresAt string                         `json:"pendingInputExpiresAt,omitempty"`
}

type assistantMessageDTO struct {
	ID             string `json:"id"`
	ConversationID string `json:"conversationId"`
	Role           string `json:"role"`
	Content        string `json:"content"`
	RunID          string `json:"runId"`
	CreatedAt      string `json:"createdAt"`
}

type assistantConversationPageDTO struct {
	Items      []assistantConversationDTO `json:"items"`
	NextCursor string                     `json:"nextCursor"`
	HasNext    bool                       `json:"hasNext"`
}

type assistantMessagePageDTO struct {
	Items      []assistantMessageDTO `json:"items"`
	NextCursor string                `json:"nextCursor"`
	HasNext    bool                  `json:"hasNext"`
}

var assistantAllowedTools = []string{
	"request_input",
	"plan_query",
	"wrongbook_query",
	"report_query",
	"plan_generate",
	"plan_update",
	"plan_delete_preview",
	"target_date_update",
	"recite_article_create",
	"recommendation_generate",
}

func (a *API) mountAssistantRoutes(mux *http.ServeMux) {
	if a.assistant == nil {
		return
	}
	mux.HandleFunc("/api/assistant/conversations", apiMethods(
		apiMethod{method: http.MethodGet, handler: a.requireBearer(a.handleListAssistantConversations)},
		apiMethod{
			method:  http.MethodPost,
			handler: a.requireBearer(a.idempotent(a.handleCreateAssistantConversation)),
		},
	))
	mux.HandleFunc("/api/assistant/conversations/{id}", apiMethods(
		apiMethod{method: http.MethodGet, handler: a.requireBearer(a.handleGetAssistantConversation)},
		apiMethod{
			method:  http.MethodPatch,
			handler: a.requireBearer(a.idempotent(a.handleRenameAssistantConversation)),
		},
		apiMethod{
			method:  http.MethodDelete,
			handler: a.requireBearer(a.idempotent(a.handleDeleteAssistantConversation)),
		},
	))
	mux.HandleFunc("/api/assistant/conversations/{id}/messages", apiMethods(apiMethod{
		method:  http.MethodGet,
		handler: a.requireBearer(a.handleGetAssistantMessages),
	}))
	mux.HandleFunc("/api/assistant/conversations/{id}/messages/stream", apiMethods(apiMethod{
		method:  http.MethodPost,
		handler: a.requireBearer(a.idempotentSSE(a.handleAssistantMessageStream)),
	}))
	mux.HandleFunc(
		"/api/assistant/conversations/{id}/runs/{runId}/approval",
		apiMethods(apiMethod{
			method:  http.MethodPost,
			handler: a.requireBearer(a.idempotentSSE(a.handleAssistantApprovalStream)),
		}),
	)
}

func (a *API) handleCreateAssistantConversation(w http.ResponseWriter, r *http.Request) {
	actor, currentSpace, lease, err := a.assistantIdentity(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	_ = actor
	var payload assistantConversationRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteError(w, r, err)
		return
	}
	if payload.SpaceID != "" && payload.SpaceID != currentSpace.ID {
		apiWriteError(w, r, errForbidden)
		return
	}
	conversation, err := a.assistant.CreateConversation(
		r.Context(),
		apiServiceRequestID(r),
		payload.Title,
		lease,
	)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	conversation.SpaceId = currentSpace.ID
	apiWriteSuccess(w, r, toAssistantConversationDTO(conversation))
}

func (a *API) handleListAssistantConversations(w http.ResponseWriter, r *http.Request) {
	_, currentSpace, lease, err := a.assistantIdentity(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	limit, err := apiAssistantLimit(r, 20)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	page, err := a.assistant.ListConversations(
		r.Context(),
		apiServiceRequestID(r),
		currentSpace.ID,
		strings.TrimSpace(r.URL.Query().Get("cursor")),
		limit,
		lease,
	)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	items := make([]assistantConversationDTO, 0, len(page.GetItems()))
	for _, item := range page.GetItems() {
		items = append(items, toAssistantConversationDTO(item))
	}
	apiWriteSuccess(w, r, assistantConversationPageDTO{
		Items:      items,
		NextCursor: page.GetNextCursor(),
		HasNext:    page.GetHasNext(),
	})
}

func (a *API) handleGetAssistantConversation(w http.ResponseWriter, r *http.Request) {
	_, _, lease, err := a.assistantIdentity(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	conversationID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	conversation, err := a.assistant.GetConversation(
		r.Context(),
		apiServiceRequestID(r),
		conversationID,
		lease,
	)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toAssistantConversationDTO(conversation))
}

func (a *API) handleRenameAssistantConversation(w http.ResponseWriter, r *http.Request) {
	_, _, lease, err := a.assistantIdentity(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	conversationID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	var payload assistantConversationRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteError(w, r, err)
		return
	}
	conversation, err := a.assistant.RenameConversation(
		r.Context(),
		apiServiceRequestID(r),
		conversationID,
		payload.Title,
		lease,
	)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toAssistantConversationDTO(conversation))
}

func (a *API) handleDeleteAssistantConversation(w http.ResponseWriter, r *http.Request) {
	_, _, lease, err := a.assistantIdentity(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	conversationID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	deleted, err := a.assistant.DeleteConversation(
		r.Context(),
		apiServiceRequestID(r),
		conversationID,
		lease,
	)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, map[string]any{"deleted": deleted, "conversationId": conversationID})
}

func (a *API) handleGetAssistantMessages(w http.ResponseWriter, r *http.Request) {
	_, _, lease, err := a.assistantIdentity(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	conversationID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	limit, err := apiAssistantLimit(r, 20)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	page, err := a.assistant.GetMessages(
		r.Context(),
		apiServiceRequestID(r),
		conversationID,
		strings.TrimSpace(r.URL.Query().Get("before")),
		limit,
		lease,
	)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	items := make([]assistantMessageDTO, 0, len(page.GetItems()))
	for _, item := range page.GetItems() {
		items = append(items, toAssistantMessageDTO(item))
	}
	apiWriteSuccess(w, r, assistantMessagePageDTO{
		Items:      items,
		NextCursor: page.GetNextCursor(),
		HasNext:    page.GetHasNext(),
	})
}

func (a *API) handleAssistantMessageStream(w http.ResponseWriter, r *http.Request) {
	if _, err := apiMutationIdempotencyKey(r); err != nil {
		apiWriteError(w, r, err)
		return
	}
	actor, currentSpace, lease, err := a.assistantIdentity(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	conversationID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	var payload assistantMessageRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteError(w, r, err)
		return
	}
	if strings.TrimSpace(payload.Content) == "" {
		apiWriteError(w, r, errInvalidRequest)
		return
	}
	payload.ClientMessageID = strings.TrimSpace(payload.ClientMessageID)
	if !validQuickReaderSessionID(payload.ClientMessageID) {
		apiWriteError(w, r, errInvalidRequest)
		return
	}
	lease.ConversationId = conversationID
	plan, err := a.assistant.ResolveTurn(r.Context(), ai.ResolveTurnRequest{
		RequestID:       apiServiceRequestID(r),
		ConversationID:  conversationID,
		ClientMessageID: payload.ClientMessageID,
		ProposedRunID:   lease.RunId,
		InputKind:       zhijianv1.InputKind_INPUT_KIND_MESSAGE,
		Lease:           lease,
	})
	if err != nil {
		log.Printf(
			"assistant message resolve failed request_id=%s conversation_id=%s: %v",
			apiServiceRequestID(r),
			conversationID,
			err,
		)
		apiWriteError(w, r, err)
		return
	}
	a.applyAssistantPlanLease(lease, plan)
	stream, err := newAPISSEWriter(w, apiServiceRequestID(r))
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	if plan.GetAction() == zhijianv1.TurnAction_TURN_ACTION_RUNNING_CONFLICT {
		_ = stream.Write(apiSSEEvent{
			Event:     "error",
			ErrorCode: "RUNNING_CONFLICT",
			Message:   "the conversation already has an active Run",
		})
		return
	}
	if plan.GetAction() == zhijianv1.TurnAction_TURN_ACTION_WAITING_INPUT {
		_ = stream.Write(apiSSEEvent{
			Event:        "start",
			Stage:        "input",
			RunID:        plan.GetRunId(),
			StateVersion: plan.GetStateVersion(),
		})
		_ = stream.Write(apiSSEEvent{
			Event:        "input_required",
			RunID:        plan.GetRunId(),
			StateVersion: plan.GetStateVersion(),
			Result: map[string]any{
				"kind":      "INPUT",
				"prompt":    plan.GetPrompt(),
				"expiresAt": apiWaitingExpiresAt(plan.GetExpiresAt(), a.waitingInputTTL),
				"reason":    "DUPLICATE_MESSAGE",
			},
		})
		return
	}
	if plan.GetAction() == zhijianv1.TurnAction_TURN_ACTION_REPLAY {
		_ = stream.Write(apiSSEEvent{Event: "start", Stage: "replay"})
		_ = stream.Write(apiSSEEvent{
			Event:        "final",
			RunID:        plan.GetRunId(),
			StateVersion: plan.GetStateVersion(),
			Result: map[string]any{
				"content": plan.GetReplayContent(),
			},
		})
		_ = stream.Write(apiSSEEvent{Event: "done"})
		return
	}
	if plan.GetAction() == zhijianv1.TurnAction_TURN_ACTION_WAITING_APPROVAL {
		_ = stream.Write(apiSSEEvent{
			Event:        "input_required",
			RunID:        plan.GetRunId(),
			StateVersion: plan.GetStateVersion(),
			Result: map[string]any{
				"kind":       "APPROVAL",
				"prompt":     plan.GetPrompt(),
				"preview":    plan.GetPreviewJson(),
				"expiresAt":  apiWaitingExpiresAt(plan.GetExpiresAt(), a.waitingApprovalTTL),
				"sequenceNo": plan.GetSequenceNo(),
				"actions":    []string{"APPROVE", "REJECT"},
			},
		})
		return
	}
	spaceContext := &zhijianv1.SpaceContext{
		PublicId:     currentSpace.ID,
		TemplateType: currentSpace.TemplateType,
		DisplayName:  currentSpace.Name,
		TargetDate:   apiAssistantDate(currentSpace.TargetDate),
	}
	if persona, personaErr := a.spaces.GetAssistantPersona(
		r.Context(),
		actor,
		currentSpace.ID,
	); personaErr == nil {
		spaceContext.AssistantName = persona.AssistantName
		spaceContext.AssistantBio = persona.Bio
	}
	if plan.GetAction() == zhijianv1.TurnAction_TURN_ACTION_NEW_RUN {
		if err := a.registerRunLease(r.Context(), actor, currentSpace.ID, lease); err != nil {
			_ = stream.Write(apiSSEEvent{
				Event:     "error",
				ErrorCode: "LEASE_REJECTED",
				Message:   "run lease could not be registered",
			})
			return
		}
		streamResult, chatErr := a.assistant.Chat(r.Context(), ai.ChatRequest{
			RequestID:            apiServiceRequestID(r),
			ConversationID:       conversationID,
			ClientMessageID:      payload.ClientMessageID,
			Content:              payload.Content,
			ExpectedStateVersion: plan.GetStateVersion(),
			SpaceContext:         spaceContext,
			Lease:                lease,
		})
		if chatErr != nil {
			a.revokeRunLease(lease)
			_ = stream.Write(apiSSEEvent{
				Event:     "error",
				ErrorCode: "ASSISTANT_UNAVAILABLE",
				Message:   "assistant service is unavailable",
			})
			return
		}
		a.relayAssistantStream(r.Context(), stream, streamResult)
		a.revokeRunLease(lease)
		return
	}
	decision := zhijianv1.ResumeDecision_RESUME_DECISION_RECOVERY
	if plan.GetAction() == zhijianv1.TurnAction_TURN_ACTION_RESUME_INPUT {
		decision = zhijianv1.ResumeDecision_RESUME_DECISION_UNSPECIFIED
	}
	if err := a.registerRunLease(r.Context(), actor, currentSpace.ID, lease); err != nil {
		_ = stream.Write(apiSSEEvent{
			Event:     "error",
			ErrorCode: "LEASE_REJECTED",
			Message:   "run lease could not be registered",
		})
		return
	}
	streamResult, resumeErr := a.assistant.ResumeRun(r.Context(), ai.ResumeRunRequest{
		RequestID:            apiServiceRequestID(r),
		ConversationID:       conversationID,
		RunID:                plan.GetRunId(),
		Content:              payload.Content,
		Decision:             decision,
		ExpectedStateVersion: plan.GetStateVersion(),
		Lease:                lease,
	})
	if resumeErr != nil {
		a.revokeRunLease(lease)
		_ = stream.Write(apiSSEEvent{
			Event:     "error",
			ErrorCode: "ASSISTANT_UNAVAILABLE",
			Message:   "assistant service is unavailable",
		})
		return
	}
	a.relayAssistantStream(r.Context(), stream, streamResult)
	a.revokeRunLease(lease)
}

func (a *API) handleAssistantApprovalStream(w http.ResponseWriter, r *http.Request) {
	if _, err := apiMutationIdempotencyKey(r); err != nil {
		apiWriteError(w, r, err)
		return
	}
	actor, currentSpace, lease, err := a.assistantIdentity(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	conversationID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	runID, err := apiPathValue(r, "runId")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	var payload assistantApprovalRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteError(w, r, err)
		return
	}
	decision, protoDecision, err := apiApprovalDecision(payload.Decision)
	if err != nil || payload.SequenceNo < 1 {
		apiWriteError(w, r, errInvalidRequest)
		return
	}
	lease.ConversationId = conversationID
	lease.RunId = runID
	plan, err := a.assistant.ResolveTurn(r.Context(), ai.ResolveTurnRequest{
		RequestID:      apiServiceRequestID(r),
		ConversationID: conversationID,
		InputKind:      zhijianv1.InputKind_INPUT_KIND_APPROVAL,
		RunID:          runID,
		SequenceNo:     payload.SequenceNo,
		Decision:       protoDecision,
		Lease:          lease,
	})
	if err != nil {
		log.Printf(
			"assistant approval resolve failed request_id=%s run_id=%s: %v",
			apiServiceRequestID(r),
			runID,
			err,
		)
		apiWriteError(w, r, err)
		return
	}
	a.applyAssistantPlanLease(lease, plan)
	if decision == zhijianv1.ResumeDecision_RESUME_DECISION_APPROVED {
		if a.approvals == nil {
			apiWriteError(w, r, errors.New("approval service is unavailable"))
			return
		}
		if _, err := a.approvals.CreateFromPreview(
			r.Context(),
			actor,
			currentSpace.ID,
			conversationID,
			runID,
			int(plan.GetSequenceNo()),
			plan.GetPendingToolName(),
			[]byte(plan.GetPreviewJson()),
			a.pendingActionTTL,
		); err != nil && !errors.Is(err, approval.ErrConflict) {
			log.Printf(
				"assistant approval grant failed request_id=%s run_id=%s: %v",
				apiServiceRequestID(r),
				runID,
				err,
			)
			apiWriteError(w, r, err)
			return
		}
	}
	if err := a.registerRunLease(r.Context(), actor, currentSpace.ID, lease); err != nil {
		log.Printf(
			"assistant approval lease registration failed request_id=%s run_id=%s: %v",
			apiServiceRequestID(r),
			runID,
			err,
		)
		apiWriteError(w, r, err)
		return
	}
	stream, err := newAPISSEWriter(w, apiServiceRequestID(r))
	if err != nil {
		a.revokeRunLease(lease)
		apiWriteError(w, r, err)
		return
	}
	streamResult, err := a.assistant.ResumeRun(r.Context(), ai.ResumeRunRequest{
		RequestID:            apiServiceRequestID(r),
		ConversationID:       conversationID,
		RunID:                runID,
		Content:              payload.Content,
		Decision:             decision,
		SequenceNo:           payload.SequenceNo,
		ExpectedStateVersion: plan.GetStateVersion(),
		Lease:                lease,
	})
	if err != nil {
		log.Printf(
			"assistant approval resume failed request_id=%s run_id=%s: %v",
			apiServiceRequestID(r),
			runID,
			err,
		)
		a.revokeRunLease(lease)
		_ = stream.Write(apiSSEEvent{
			Event:     "error",
			ErrorCode: "ASSISTANT_UNAVAILABLE",
			Message:   "assistant service is unavailable",
		})
		return
	}
	a.relayAssistantStream(r.Context(), stream, streamResult)
	a.revokeRunLease(lease)
}

func (a *API) registerRunLease(
	ctx context.Context,
	actor string,
	spaceID string,
	runLease *zhijianv1.RunLease,
) error {
	if a.leases == nil {
		return nil
	}
	expiresAt := time.Unix(runLease.GetExpiresAtUnix(), 0).UTC()
	return a.leases.Register(ctx, lease.Record{
		RunID:          runLease.GetRunId(),
		LeaseID:        runLease.GetLeaseId(),
		Generation:     uint64(runLease.GetLeaseGeneration()),
		UserPublicID:   actor,
		SpacePublicID:  spaceID,
		ConversationID: runLease.GetConversationId(),
		ExpiresAt:      expiresAt,
	})
}

func (a *API) revokeRunLease(runLease *zhijianv1.RunLease) {
	if a.leases == nil || runLease.GetRunId() == "" {
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	_ = a.leases.Revoke(ctx, runLease.GetRunId(), uint64(runLease.GetLeaseGeneration()))
}

func (a *API) assistantIdentity(
	r *http.Request,
) (string, space.Space, *zhijianv1.RunLease, error) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		return "", space.Space{}, nil, err
	}
	currentSpace, err := a.spaces.GetCurrentSpace(r.Context(), actor)
	if err != nil {
		return "", space.Space{}, nil, err
	}
	lease, err := ai.NewRunLease(
		actor,
		currentSpace.ID,
		"",
		assistantAllowedTools,
		a.runLeaseTTL,
	)
	if err != nil {
		return "", space.Space{}, nil, err
	}
	return actor, currentSpace, lease, nil
}

func (a *API) applyAssistantPlanLease(
	lease *zhijianv1.RunLease,
	plan *zhijianv1.ResolveTurnResponse,
) {
	if plan.GetRunId() != "" {
		lease.RunId = plan.GetRunId()
	}
	if plan.GetLeaseId() != "" {
		lease.LeaseId = plan.GetLeaseId()
	}
	if plan.GetLeaseGeneration() > 0 {
		lease.LeaseGeneration = plan.GetLeaseGeneration()
	}
}

func (a *API) relayAssistantStream(
	ctx context.Context,
	writer *apiSSEWriter,
	stream ai.HarnessEventStream,
) {
	type receiveResult struct {
		event *zhijianv1.HarnessEvent
		err   error
	}
	received := make(chan receiveResult, 1)
	go func() {
		for {
			event, err := stream.Recv()
			select {
			case received <- receiveResult{event: event, err: err}:
			case <-ctx.Done():
				return
			}
			if err != nil {
				return
			}
		}
	}()
	heartbeat := a.sseHeartbeat
	if heartbeat <= 0 {
		heartbeat = 15 * time.Second
	}
	ticker := time.NewTicker(heartbeat)
	defer ticker.Stop()
	terminalSent := false
	for {
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
			if err := writer.Write(apiSSEEvent{Event: "heartbeat"}); err != nil {
				return
			}
		case item := <-received:
			if errors.Is(item.err, io.EOF) {
				if !terminalSent {
					_ = writer.Write(apiSSEEvent{
						Event:     "error",
						ErrorCode: "STREAM_EOF",
						Message:   "assistant stream ended without a terminal event",
					})
				}
				return
			}
			if item.err != nil {
				if status.Code(item.err) == codes.Canceled {
					if !terminalSent {
						_ = writer.Write(apiSSEEvent{Event: "cancelled"})
					}
					return
				}
				if !terminalSent {
					_ = writer.Write(apiSSEEvent{
						Event:     "error",
						ErrorCode: "ASSISTANT_STREAM_FAILED",
						Message:   "assistant stream ended unexpectedly",
					})
				}
				return
			}
			event := item.event
			var result any
			if event.GetResultJson() != "" {
				result = jsonRawValue(event.GetResultJson())
			}
			if err := writer.Write(apiSSEEvent{
				Event:        event.GetEvent(),
				RunID:        event.GetRunId(),
				ResourceID:   event.GetResourceId(),
				StateVersion: event.GetStateVersion(),
				Stage:        event.GetStage(),
				Field:        event.GetField(),
				Delta:        event.GetDelta(),
				Result:       result,
				ErrorCode:    event.GetErrorCode(),
				Message:      event.GetErrorMessage(),
			}); err != nil {
				return
			}
			if assistantTerminalEvent(event.GetEvent()) {
				terminalSent = true
			}
		}
	}
}

func assistantTerminalEvent(event string) bool {
	switch event {
	case "done", "error", "cancelled", "input_required":
		return true
	default:
		return false
	}
}

func toAssistantConversationDTO(item *zhijianv1.Conversation) assistantConversationDTO {
	var pendingApproval *assistantPendingApprovalDTO
	if pending := item.GetPendingApproval(); pending != nil && strings.TrimSpace(pending.GetRunId()) != "" {
		actions := pending.GetActions()
		if len(actions) == 0 {
			actions = []string{"APPROVE", "REJECT"}
		}
		var preview any = map[string]any{}
		if raw := strings.TrimSpace(pending.GetPreviewJson()); raw != "" {
			preview = jsonRawValue(raw)
		}
		pendingApproval = &assistantPendingApprovalDTO{
			RunID:      pending.GetRunId(),
			SequenceNo: pending.GetSequenceNo(),
			ToolName:   pending.GetToolName(),
			Prompt:     pending.GetPrompt(),
			Preview:    preview,
			ExpiresAt:  pending.GetExpiresAt(),
			Actions:    actions,
		}
	}
	return assistantConversationDTO{
		ID:                    item.GetId(),
		SpaceID:               item.GetSpaceId(),
		Title:                 item.GetTitle(),
		State:                 assistantConversationState(item.GetState()),
		ActiveRunID:           assistantOptionalString(item.GetActiveRunId()),
		LastRunID:             item.GetLastRunId(),
		LastMessageAt:         item.GetLastMessageAt(),
		CreatedAt:             item.GetCreatedAt(),
		UpdatedAt:             item.GetUpdatedAt(),
		PendingApproval:       pendingApproval,
		PendingInputPrompt:    strings.TrimSpace(item.GetPendingInputPrompt()),
		PendingInputExpiresAt: strings.TrimSpace(item.GetPendingInputExpiresAt()),
	}
}

func assistantConversationState(state zhijianv1.ConversationState) string {
	return strings.TrimPrefix(state.String(), "CONVERSATION_STATE_")
}

func assistantOptionalString(value string) *string {
	value = strings.TrimSpace(value)
	if value == "" {
		return nil
	}
	return &value
}

func toAssistantMessageDTO(item *zhijianv1.ConversationMessage) assistantMessageDTO {
	return assistantMessageDTO{
		ID:             item.GetId(),
		ConversationID: item.GetConversationId(),
		Role:           item.GetRole(),
		Content:        item.GetContent(),
		RunID:          item.GetRunId(),
		CreatedAt:      item.GetCreatedAt(),
	}
}

func apiAssistantLimit(r *http.Request, defaultValue int32) (int32, error) {
	raw := strings.TrimSpace(r.URL.Query().Get("limit"))
	if raw == "" {
		return defaultValue, nil
	}
	value, err := strconv.Atoi(raw)
	if err != nil || value < 1 || value > 100 {
		return 0, errInvalidRequest
	}
	return int32(value), nil
}

func apiApprovalDecision(
	value string,
) (zhijianv1.ResumeDecision, zhijianv1.ResumeDecision, error) {
	switch strings.ToUpper(strings.TrimSpace(value)) {
	case "APPROVE":
		decision := zhijianv1.ResumeDecision_RESUME_DECISION_APPROVED
		return decision, decision, nil
	case "REJECT":
		decision := zhijianv1.ResumeDecision_RESUME_DECISION_REJECTED
		return decision, decision, nil
	default:
		return 0, 0, errInvalidRequest
	}
}

func apiAssistantDate(value *time.Time) string {
	if value == nil {
		return ""
	}
	return value.UTC().Format("2006-01-02")
}

func apiWaitingExpiresAt(value string, ttl time.Duration) string {
	if strings.TrimSpace(value) != "" {
		return value
	}
	if ttl <= 0 {
		return ""
	}
	return time.Now().UTC().Add(ttl).Format(time.RFC3339Nano)
}

func jsonRawValue(value string) any {
	var decoded any
	if err := json.Unmarshal([]byte(value), &decoded); err != nil {
		return value
	}
	return decoded
}

var _ AssistantService = (*ai.Client)(nil)
