package httptransport

import (
	"encoding/json"
	"net/http"
	"testing"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/auth"
	"github.com/Kuaghara/complection/business-api/internal/security"
	"github.com/Kuaghara/complection/business-api/internal/space"
)

func TestSpaceTemplatesArePublicAndStatic(t *testing.T) {
	handler := apiNewTestRouter(t, &fakeAuthService{}, &fakeSpaceService{}, &fakeAccessTokenVerifier{})
	response := apiPerformRequest(t, handler, http.MethodGet, "/api/spaces/templates", "", "", "")

	envelope := apiAssertCode(t, response, http.StatusOK, apiCodeOK)
	var templates []spaceTemplateDTO
	if err := json.Unmarshal(envelope.Data, &templates); err != nil {
		t.Fatalf("decode templates: %v", err)
	}
	if len(templates) < 3 {
		t.Fatalf("template count = %d, want at least 3", len(templates))
	}
	if templates[0].TemplateType != "考研" || len(templates[0].DefaultSecondaryFeatures) == 0 {
		t.Fatalf("unexpected first template: %+v", templates[0])
	}
}

func TestAllSpaceRoutesUseAuthenticatedIdentityAndReturnEnvelope(t *testing.T) {
	item := apiTestSpace()
	persona := space.AssistantPersona{
		UserID:        "usr_token",
		SpaceID:       item.ID,
		AssistantName: "知",
		AvatarKey:     "book",
		Bio:           "一起学习",
		UpdatedAt:     time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC),
	}
	config := space.WorkspaceConfig{
		UserID:            "usr_token",
		SpaceID:           item.ID,
		SecondaryFeatures: []string{space.FeaturePhotoSolve},
		UpdatedAt:         time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC),
	}
	feature := space.FeatureData{
		UserID:      "usr_token",
		SpaceID:     item.ID,
		FeatureCode: space.FeatureCommonResourceList,
		Payload:     json.RawMessage(`{"items":[]}`),
		UpdatedAt:   time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC),
	}
	spaces := &fakeSpaceService{
		spaces:    []space.Space{item},
		current:   item,
		created:   item,
		updated:   item,
		deleted:   item,
		activated: item,
		persona:   persona,
		config:    config,
		feature:   feature,
	}
	verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{
		UserPublicID: "usr_token",
		Username:     "demo",
	}}
	handler := apiNewTestRouter(t, &fakeAuthService{}, spaces, verifier)

	tests := []struct {
		name   string
		method string
		path   string
		body   string
	}{
		{name: "list", method: http.MethodGet, path: "/api/spaces?userId=usr_attacker"},
		{name: "current", method: http.MethodGet, path: "/api/spaces/current?userId=usr_attacker"},
		{
			name:   "create",
			method: http.MethodPost,
			path:   "/api/spaces?userId=usr_attacker",
			body:   `{"name":"考研冲刺","templateType":"考研","targetDate":"2026-12-20"}`,
		},
		{
			name:   "update",
			method: http.MethodPut,
			path:   "/api/spaces/space-1?userId=usr_attacker",
			body:   `{"goal":"上岸","targetDate":"2026-12-20"}`,
		},
		{name: "delete", method: http.MethodDelete, path: "/api/spaces/space-1?userId=usr_attacker"},
		{name: "activate", method: http.MethodPost, path: "/api/spaces/space-1/activate?userId=usr_attacker"},
		{name: "get persona", method: http.MethodGet, path: "/api/spaces/space-1/assistant-persona?userId=usr_attacker"},
		{
			name:   "update persona",
			method: http.MethodPut,
			path:   "/api/spaces/space-1/assistant-persona",
			body:   `{"assistantName":"知","avatarKey":"star","bio":"一起学习"}`,
		},
		{name: "get workspace config", method: http.MethodGet, path: "/api/spaces/space-1/workspace-config"},
		{
			name:   "update workspace config",
			method: http.MethodPut,
			path:   "/api/spaces/space-1/workspace-config",
			body:   `{"secondaryFeatures":["photo_solve"]}`,
		},
		{
			name:   "get feature data",
			method: http.MethodGet,
			path:   "/api/spaces/space-1/feature-data/" + space.FeatureCommonResourceList + "?userId=usr_attacker",
		},
		{
			name:   "put feature data",
			method: http.MethodPut,
			path:   "/api/spaces/space-1/feature-data/" + space.FeatureCommonResourceList,
			body:   `{"items":[]}`,
		},
		{
			name:   "delete feature data",
			method: http.MethodDelete,
			path:   "/api/spaces/space-1/feature-data/" + space.FeatureCommonResourceList,
		},
	}

	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			response := apiPerformRequest(t, handler, test.method, test.path, test.body, "access-token", "")
			apiAssertCode(t, response, http.StatusOK, apiCodeOK)
			if spaces.lastActor != "usr_token" {
				t.Fatalf("actor = %q, want authenticated usr_token", spaces.lastActor)
			}
			if spaces.lastSpaceID != "" && spaces.lastSpaceID != "space-1" {
				t.Fatalf("space ID = %q", spaces.lastSpaceID)
			}
		})
	}

	if spaces.lastCreateInput.TargetDate == nil ||
		spaces.lastCreateInput.TargetDate.Format("2006-01-02") != "2026-12-20" {
		t.Fatalf("create targetDate = %v", spaces.lastCreateInput.TargetDate)
	}
	if spaces.lastUpdateInput.Goal == nil || *spaces.lastUpdateInput.Goal != "上岸" {
		t.Fatalf("update input = %+v", spaces.lastUpdateInput)
	}
	if spaces.lastPersonaInput.AssistantName != "知" || spaces.lastPersonaInput.AvatarKey != "star" {
		t.Fatalf("persona input = %+v", spaces.lastPersonaInput)
	}
	if len(spaces.lastFeatures) != 1 || spaces.lastFeatures[0] != space.FeaturePhotoSolve {
		t.Fatalf("workspace features = %v", spaces.lastFeatures)
	}
	if string(spaces.lastPayload) != `{"items":[]}` {
		t.Fatalf("feature payload = %s", spaces.lastPayload)
	}
}

func TestSpaceIdentityIsNeverReadFromBody(t *testing.T) {
	spaces := &fakeSpaceService{created: apiTestSpace()}
	verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_token"}}
	handler := apiNewTestRouter(t, &fakeAuthService{}, spaces, verifier)

	response := apiPerformRequest(
		t,
		handler,
		http.MethodPost,
		"/api/spaces?userId=usr_attacker",
		`{"name":"考研冲刺","templateType":"考研","userId":"usr_attacker"}`,
		"access-token",
		"",
	)

	apiAssertCode(t, response, http.StatusBadRequest, apiCodeInvalid)
	if spaces.lastActor != "" {
		t.Fatalf("space service was called with actor %q", spaces.lastActor)
	}
}

func TestClearSpaceCountdownUsesAuthenticatedSpaceAndClearsTargetDate(t *testing.T) {
	item := apiTestSpace()
	item.TargetDate = nil
	spaces := &fakeSpaceService{updated: item}
	verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_token"}}
	handler := apiNewTestRouter(t, &fakeAuthService{}, spaces, verifier)

	response := apiPerformRequest(
		t,
		handler,
		http.MethodDelete,
		"/api/spaces/space-1/countdown?userId=usr_attacker",
		"",
		"access-token",
		"",
	)
	apiAssertCode(t, response, http.StatusOK, apiCodeOK)

	if spaces.lastActor != "usr_token" || spaces.lastSpaceID != "space-1" {
		t.Fatalf("clear countdown actor=%q space=%q", spaces.lastActor, spaces.lastSpaceID)
	}
	if !spaces.lastUpdateInput.ClearTargetDate {
		t.Fatalf("clear countdown input = %+v", spaces.lastUpdateInput)
	}
}

func TestSpaceErrorsMapToStableCodes(t *testing.T) {
	tests := []struct {
		name       string
		method     string
		path       string
		body       string
		configure  func(*fakeSpaceService)
		wantStatus int
		wantCode   int
	}{
		{
			name:   "forbidden",
			method: http.MethodGet,
			path:   "/api/spaces",
			configure: func(service *fakeSpaceService) {
				service.listErr = errForbidden
			},
			wantStatus: http.StatusForbidden,
			wantCode:   apiCodeForbidden,
		},
		{
			name:   "cross-user becomes not found",
			method: http.MethodPut,
			path:   "/api/spaces/space-other",
			body:   `{"goal":"new"}`,
			configure: func(service *fakeSpaceService) {
				service.updateErr = space.ErrSpaceNotFound
			},
			wantStatus: http.StatusNotFound,
			wantCode:   apiCodeNotFound,
		},
		{
			name:   "no active space",
			method: http.MethodGet,
			path:   "/api/spaces/current",
			configure: func(service *fakeSpaceService) {
				service.currentErr = space.ErrNoActiveSpace
			},
			wantStatus: http.StatusConflict,
			wantCode:   apiCodeNoActiveSpace,
		},
		{
			name:       "feature payload invalid",
			method:     http.MethodPut,
			path:       "/api/spaces/space-1/feature-data/" + space.FeatureCommonResourceList,
			body:       `not-json`,
			wantStatus: http.StatusBadRequest,
			wantCode:   apiCodeInvalid,
		},
	}

	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			spaces := &fakeSpaceService{}
			if test.configure != nil {
				test.configure(spaces)
			}
			verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_token"}}
			handler := apiNewTestRouter(t, &fakeAuthService{}, spaces, verifier)
			response := apiPerformRequest(t, handler, test.method, test.path, test.body, "access-token", "")
			envelope := apiAssertCode(t, response, test.wantStatus, test.wantCode)
			if string(envelope.Data) != "null" {
				t.Fatalf("error data = %s, want null", envelope.Data)
			}
		})
	}
}

func TestAPIClassifyErrorCoversApprovedCodes(t *testing.T) {
	tests := []struct {
		name     string
		err      error
		wantCode int
	}{
		{name: "invalid", err: errInvalidRequest, wantCode: apiCodeInvalid},
		{name: "unauthenticated", err: errUnauthenticated, wantCode: apiCodeUnauthenticated},
		{name: "refresh replay", err: auth.ErrRefreshReplay, wantCode: apiCodeRefreshReplay},
		{name: "forbidden", err: errForbidden, wantCode: apiCodeForbidden},
		{name: "not found", err: space.ErrSpaceNotFound, wantCode: apiCodeNotFound},
		{name: "no active space", err: space.ErrNoActiveSpace, wantCode: apiCodeNoActiveSpace},
		{name: "idempotency conflict", err: errIdempotencyConflict, wantCode: apiCodeIdempotencyConflict},
		{name: "operation running", err: errOperationInProgress, wantCode: apiCodeOperationRunning},
	}

	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			problem := apiClassifyError(test.err)
			if problem.code != test.wantCode {
				t.Fatalf("code = %d, want %d", problem.code, test.wantCode)
			}
		})
	}
}
