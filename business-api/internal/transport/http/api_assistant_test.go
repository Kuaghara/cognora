package httptransport

import (
	"context"
	"io"
	"net/http"
	"strings"
	"testing"
	"time"

	zhijianv1 "github.com/Kuaghara/complection/api/proto/gen/go/zhijian/v1"
	"github.com/Kuaghara/complection/business-api/internal/ai"
	"github.com/Kuaghara/complection/business-api/internal/idempotency"
	"github.com/Kuaghara/complection/business-api/internal/security"
)

type fakeAssistantService struct {
	plan        *zhijianv1.ResolveTurnResponse
	chatStream  ai.HarnessEventStream
	lastChat    ai.ChatRequest
	saved       *zhijianv1.Conversation
	corrected   *zhijianv1.CorrectTextResponse
	lastSave    ai.SaveQuickReaderConversationRequest
	lastCorrect ai.CorrectTextRequest
}

func (f *fakeAssistantService) CreateConversation(
	context.Context,
	string,
	string,
	*zhijianv1.RunLease,
) (*zhijianv1.Conversation, error) {
	return &zhijianv1.Conversation{}, nil
}

func (f *fakeAssistantService) ListConversations(
	context.Context,
	string,
	string,
	string,
	int32,
	*zhijianv1.RunLease,
) (*zhijianv1.ConversationPage, error) {
	return &zhijianv1.ConversationPage{}, nil
}

func (f *fakeAssistantService) GetConversation(
	context.Context,
	string,
	string,
	*zhijianv1.RunLease,
) (*zhijianv1.Conversation, error) {
	return &zhijianv1.Conversation{}, nil
}

func (f *fakeAssistantService) GetMessages(
	context.Context,
	string,
	string,
	string,
	int32,
	*zhijianv1.RunLease,
) (*zhijianv1.ConversationMessagePage, error) {
	return &zhijianv1.ConversationMessagePage{}, nil
}

func (f *fakeAssistantService) RenameConversation(
	context.Context,
	string,
	string,
	string,
	*zhijianv1.RunLease,
) (*zhijianv1.Conversation, error) {
	return &zhijianv1.Conversation{}, nil
}

func (f *fakeAssistantService) DeleteConversation(
	context.Context,
	string,
	string,
	*zhijianv1.RunLease,
) (bool, error) {
	return true, nil
}

func (f *fakeAssistantService) ResolveTurn(
	context.Context,
	ai.ResolveTurnRequest,
) (*zhijianv1.ResolveTurnResponse, error) {
	return f.plan, nil
}

func (f *fakeAssistantService) Chat(
	_ context.Context,
	request ai.ChatRequest,
) (ai.HarnessEventStream, error) {
	f.lastChat = request
	return f.chatStream, nil
}

func (f *fakeAssistantService) ResumeRun(
	context.Context,
	ai.ResumeRunRequest,
) (ai.HarnessEventStream, error) {
	return f.chatStream, nil
}

func (f *fakeAssistantService) QuickReaderChat(
	context.Context,
	ai.QuickReaderChatRequest,
) (ai.HarnessEventStream, error) {
	return f.chatStream, nil
}

func (f *fakeAssistantService) SaveQuickReaderConversation(
	_ context.Context,
	request ai.SaveQuickReaderConversationRequest,
) (*zhijianv1.Conversation, error) {
	f.lastSave = request
	if f.saved == nil {
		f.saved = &zhijianv1.Conversation{}
	}
	return f.saved, nil
}

func (f *fakeAssistantService) CorrectText(
	_ context.Context,
	request ai.CorrectTextRequest,
) (*zhijianv1.CorrectTextResponse, error) {
	f.lastCorrect = request
	if f.corrected == nil {
		f.corrected = &zhijianv1.CorrectTextResponse{}
	}
	return f.corrected, nil
}

type fakeHarnessStream struct {
	events []*zhijianv1.HarnessEvent
	index  int
}

func (s *fakeHarnessStream) Recv() (*zhijianv1.HarnessEvent, error) {
	if s.index >= len(s.events) {
		return nil, io.EOF
	}
	event := s.events[s.index]
	s.index++
	return event, nil
}

func TestAssistantMessageStreamResolvesRunAndRelaysSSE(t *testing.T) {
	stream := &fakeHarnessStream{events: []*zhijianv1.HarnessEvent{
		{Event: "start", RequestId: "request-1", RunId: "run-1", Seq: 1},
		{
			Event:     "delta",
			RequestId: "request-1",
			RunId:     "run-1",
			Seq:       2,
			Field:     "content",
			Delta:     "你好",
		},
		{
			Event:      "final",
			RequestId:  "request-1",
			RunId:      "run-1",
			Seq:        3,
			ResultJson: `{"content":"你好"}`,
		},
		{Event: "done", RequestId: "request-1", RunId: "run-1", Seq: 4},
	}}
	assistant := &fakeAssistantService{
		plan: &zhijianv1.ResolveTurnResponse{
			Action:            zhijianv1.TurnAction_TURN_ACTION_NEW_RUN,
			RunId:             "run-1",
			StateVersion:      1,
			LeaseGeneration:   1,
			LeaseId:           "lease-1",
			ConversationState: zhijianv1.ConversationState_CONVERSATION_STATE_RUNNING,
			RunStatus:         zhijianv1.RunStatus_RUN_STATUS_RUNNING,
		},
		chatStream: stream,
	}
	idempotencyService := &fakeIdempotencyService{claim: idempotency.ClaimResult{Acquired: true}}
	handler := apiNewTestRouterWithDependencies(t, APIDependencies{
		Auth:        &fakeAuthService{},
		Spaces:      &fakeSpaceService{current: apiTestSpace()},
		Tickets:     &fakeWSTicketService{},
		Plans:       &fakePlanService{},
		Assistant:   assistant,
		Idempotency: idempotencyService,
		AccessTokenVerifier: &fakeAccessTokenVerifier{
			claims: security.AccessTokenClaims{UserPublicID: "usr_token"},
		},
	})
	recorder := apiPerformRequest(
		t,
		handler,
		http.MethodPost,
		"/api/assistant/conversations/conv_1/messages/stream",
		`{"content":"你好","clientMessageId":"client-1"}`,
		"token",
		"request-1",
		map[string]string{"Idempotency-Key": "idem-assistant-1"},
	)
	if recorder.Code != http.StatusOK {
		t.Fatalf("status = %d; body=%s", recorder.Code, recorder.Body.String())
	}
	body := recorder.Body.String()
	for _, expected := range []string{
		"event: start",
		"event: delta",
		`"delta":"你好"`,
		"event: final",
		"event: done",
	} {
		if !strings.Contains(body, expected) {
			t.Fatalf("missing %q in SSE body: %s", expected, body)
		}
	}
	if assistant.lastChat.Lease.RunId != "run-1" ||
		assistant.lastChat.Lease.LeaseId != "lease-1" ||
		assistant.lastChat.Content != "你好" {
		t.Fatalf("unexpected chat request: %+v", assistant.lastChat)
	}
	if idempotencyService.completeCall != 1 {
		t.Fatalf("idempotent stream completions = %d, want 1", idempotencyService.completeCall)
	}
}

var _ AssistantService = (*fakeAssistantService)(nil)

func TestAPIWaitingExpiresAtUsesConfiguredTTL(t *testing.T) {
	before := time.Now().UTC()
	value := apiWaitingExpiresAt("", 30*time.Minute)
	expiresAt, err := time.Parse(time.RFC3339Nano, value)
	if err != nil {
		t.Fatalf("parse expiresAt %q: %v", value, err)
	}
	if expiresAt.Before(before.Add(29*time.Minute)) || expiresAt.After(before.Add(31*time.Minute)) {
		t.Fatalf("expiresAt = %s, want approximately 30m from now", expiresAt)
	}
}
