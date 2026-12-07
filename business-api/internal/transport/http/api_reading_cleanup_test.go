package httptransport

import (
	"encoding/json"
	"net/http"
	"testing"

	zhijianv1 "github.com/Kuaghara/complection/api/proto/gen/go/zhijian/v1"
	"github.com/Kuaghara/complection/business-api/internal/security"
)

func TestSaveQuickReaderConversationUsesLeaseAndIsIdempotentAtAIBoundary(t *testing.T) {
	assistant := &fakeAssistantService{
		saved: &zhijianv1.Conversation{Id: "CONVERSATION1"},
	}
	spaces := &fakeSpaceService{current: apiTestSpace()}
	dependencies := apiTestDependencies(
		&fakeAuthService{},
		spaces,
		&fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_token"}},
	)
	dependencies.Assistant = assistant
	handler := apiNewTestRouterWithDependencies(t, dependencies)

	response := apiPerformRequest(
		t,
		handler,
		http.MethodPost,
		"/api/reading/quick-ai/quick-session-1/save-to-assistant",
		`{"title":null}`,
		"access-token",
		"",
	)
	envelope := apiAssertCode(t, response, http.StatusOK, apiCodeOK)
	var payload struct {
		ConversationID string `json:"conversationId"`
	}
	if err := json.Unmarshal(envelope.Data, &payload); err != nil {
		t.Fatalf("decode save response: %v", err)
	}
	if payload.ConversationID != "CONVERSATION1" {
		t.Fatalf("conversationId = %q", payload.ConversationID)
	}
	if assistant.lastSave.QuickSessionID != "quick-session-1" ||
		assistant.lastSave.SpaceID != spaces.current.ID ||
		assistant.lastSave.Lease == nil ||
		assistant.lastSave.Lease.UserId != "usr_token" ||
		assistant.lastSave.Lease.SpaceId != spaces.current.ID {
		t.Fatalf("save request = %+v", assistant.lastSave)
	}
}

func TestWrongBookCleanupAutoAppliesOnlySafeHighConfidenceCorrection(t *testing.T) {
	assistant := &fakeAssistantService{corrected: &zhijianv1.CorrectTextResponse{
		RawText:           "已知 x~2+1，求值",
		CorrectedText:     "已知 x²+1，求值",
		Confidence:        0.95,
		NeedsConfirmation: false,
		Corrections: []*zhijianv1.TextCorrection{
			{
				From: "x~2",
				To:   "x²",
				Type: zhijianv1.CorrectionType_CORRECTION_TYPE_FORMAT,
			},
		},
	}}
	wrongBooks := &fakeWrongBookService{corrected: true}
	spaces := &fakeSpaceService{current: apiTestSpace()}
	dependencies := apiTestDependencies(
		&fakeAuthService{},
		spaces,
		&fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_token"}},
	)
	dependencies.Assistant = assistant
	dependencies.WrongBook = wrongBooks
	handler := apiNewTestRouterWithDependencies(t, dependencies)

	response := apiPerformRequest(
		t,
		handler,
		http.MethodPost,
		"/api/wrongbook/cleanup",
		`{"rawText":"已知 x~2+1，求值","sourceRecordId":"PHOTO1","textKind":"QUESTION"}`,
		"access-token",
		"",
	)
	envelope := apiAssertCode(t, response, http.StatusOK, apiCodeOK)
	var payload wrongBookCleanupDTO
	if err := json.Unmarshal(envelope.Data, &payload); err != nil {
		t.Fatalf("decode cleanup response: %v", err)
	}
	if !payload.AutoApplied || payload.NeedsConfirmation ||
		payload.CorrectedText != "已知 x²+1，求值" {
		t.Fatalf("cleanup response = %+v", payload)
	}
	if assistant.lastCorrect.TextKind != zhijianv1.TextKind_TEXT_KIND_QUESTION ||
		assistant.lastCorrect.SourceRecordID != "PHOTO1" {
		t.Fatalf("correct text request = %+v", assistant.lastCorrect)
	}
	if wrongBooks.lastSource != "PHOTO1" || wrongBooks.lastCorrect != "已知 x²+1，求值" {
		t.Fatalf(
			"wrong-book persistence source=%q corrected=%q",
			wrongBooks.lastSource,
			wrongBooks.lastCorrect,
		)
	}
}

func TestWrongBookCleanupRequiresConfirmationWhenFormulaTokensChange(t *testing.T) {
	assistant := &fakeAssistantService{corrected: &zhijianv1.CorrectTextResponse{
		RawText:       "x+1",
		CorrectedText: "x+2",
		Confidence:    0.99,
		Corrections: []*zhijianv1.TextCorrection{
			{
				From: "1",
				To:   "2",
				Type: zhijianv1.CorrectionType_CORRECTION_TYPE_TYPO,
			},
		},
	}}
	wrongBooks := &fakeWrongBookService{corrected: true}
	dependencies := apiTestDependencies(
		&fakeAuthService{},
		&fakeSpaceService{current: apiTestSpace()},
		&fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_token"}},
	)
	dependencies.Assistant = assistant
	dependencies.WrongBook = wrongBooks
	handler := apiNewTestRouterWithDependencies(t, dependencies)

	response := apiPerformRequest(
		t,
		handler,
		http.MethodPost,
		"/api/wrongbook/cleanup",
		`{"rawText":"x+1","sourceRecordId":"PHOTO2","textKind":"QUESTION"}`,
		"access-token",
		"",
	)
	envelope := apiAssertCode(t, response, http.StatusOK, apiCodeOK)
	var payload wrongBookCleanupDTO
	if err := json.Unmarshal(envelope.Data, &payload); err != nil {
		t.Fatalf("decode cleanup response: %v", err)
	}
	if payload.AutoApplied || !payload.NeedsConfirmation {
		t.Fatalf("cleanup response = %+v", payload)
	}
	if wrongBooks.lastCorrect != "" {
		t.Fatalf("unsafe correction persisted as %q", wrongBooks.lastCorrect)
	}
}

var _ WrongBookService = (*fakeWrongBookService)(nil)
