package httptransport

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/auth"
	"github.com/Kuaghara/complection/business-api/internal/security"
	"github.com/Kuaghara/complection/business-api/internal/space"
	"github.com/Kuaghara/complection/business-api/internal/user"
	"github.com/Kuaghara/complection/business-api/internal/util"
)

type fakeAuthService struct {
	session auth.SessionDTO
	profile user.ProfileDTO

	registerErr  error
	loginErr     error
	refreshErr   error
	logoutErr    error
	logoutAllErr error
	profileErr   error

	lastRegisterInput auth.RegisterInput
	lastLoginInput    auth.LoginInput
	lastRefreshInput  auth.RefreshInput
	lastLogoutInput   auth.LogoutCurrentInput
	lastActor         string
	lastProfileInput  auth.UpdateProfileInput
}

func (f *fakeAuthService) Register(_ context.Context, input auth.RegisterInput) (auth.SessionDTO, error) {
	f.lastRegisterInput = input
	return f.session, f.registerErr
}

func (f *fakeAuthService) Login(_ context.Context, input auth.LoginInput) (auth.SessionDTO, error) {
	f.lastLoginInput = input
	return f.session, f.loginErr
}

func (f *fakeAuthService) Refresh(_ context.Context, input auth.RefreshInput) (auth.SessionDTO, error) {
	f.lastRefreshInput = input
	return f.session, f.refreshErr
}

func (f *fakeAuthService) LogoutCurrent(_ context.Context, input auth.LogoutCurrentInput) error {
	f.lastLogoutInput = input
	return f.logoutErr
}

func (f *fakeAuthService) LogoutAll(_ context.Context, userPublicID string) error {
	f.lastActor = userPublicID
	return f.logoutAllErr
}

func (f *fakeAuthService) UpdateProfile(
	_ context.Context,
	userPublicID string,
	input auth.UpdateProfileInput,
) (user.ProfileDTO, error) {
	f.lastActor = userPublicID
	f.lastProfileInput = input
	return f.profile, f.profileErr
}

type fakeAccessTokenVerifier struct {
	claims    security.AccessTokenClaims
	err       error
	lastToken string
}

func (f *fakeAccessTokenVerifier) VerifyAccessToken(raw string) (security.AccessTokenClaims, error) {
	f.lastToken = raw
	return f.claims, f.err
}

type fakeSpaceService struct {
	spaces    []space.Space
	current   space.Space
	created   space.Space
	updated   space.Space
	deleted   space.Space
	activated space.Space
	persona   space.AssistantPersona
	config    space.WorkspaceConfig
	feature   space.FeatureData

	listErr       error
	currentErr    error
	createErr     error
	updateErr     error
	deleteErr     error
	activateErr   error
	personaGetErr error
	personaPutErr error
	configGetErr  error
	configPutErr  error
	featureGetErr error
	featurePutErr error
	featureDelErr error

	lastActor        string
	lastSpaceID      string
	lastFeatureCode  string
	lastPayload      json.RawMessage
	lastCreateInput  space.CreateSpaceInput
	lastUpdateInput  space.UpdateSpaceInput
	lastPersonaInput space.UpdateAssistantPersonaInput
	lastFeatures     []string
}

func (f *fakeSpaceService) ListSpaces(_ context.Context, actorUserID string) ([]space.Space, error) {
	f.lastActor = actorUserID
	return f.spaces, f.listErr
}

func (f *fakeSpaceService) GetCurrentSpace(_ context.Context, actorUserID string) (space.Space, error) {
	f.lastActor = actorUserID
	return f.current, f.currentErr
}

func (f *fakeSpaceService) CreateAndActivate(
	_ context.Context,
	actorUserID string,
	input space.CreateSpaceInput,
) (space.Space, error) {
	f.lastActor = actorUserID
	f.lastCreateInput = input
	return f.created, f.createErr
}

func (f *fakeSpaceService) UpdateSpace(
	_ context.Context,
	actorUserID string,
	spaceID string,
	input space.UpdateSpaceInput,
) (space.Space, error) {
	f.lastActor = actorUserID
	f.lastSpaceID = spaceID
	f.lastUpdateInput = input
	return f.updated, f.updateErr
}

func (f *fakeSpaceService) SoftDeleteSpace(_ context.Context, actorUserID, spaceID string) error {
	f.lastActor = actorUserID
	f.lastSpaceID = spaceID
	return f.deleteErr
}

func (f *fakeSpaceService) ActivateSpace(_ context.Context, actorUserID, spaceID string) (space.Space, error) {
	f.lastActor = actorUserID
	f.lastSpaceID = spaceID
	return f.activated, f.activateErr
}

func (f *fakeSpaceService) GetAssistantPersona(
	_ context.Context,
	actorUserID string,
	spaceID string,
) (space.AssistantPersona, error) {
	f.lastActor = actorUserID
	f.lastSpaceID = spaceID
	return f.persona, f.personaGetErr
}

func (f *fakeSpaceService) UpdateAssistantPersona(
	_ context.Context,
	actorUserID string,
	spaceID string,
	input space.UpdateAssistantPersonaInput,
) (space.AssistantPersona, error) {
	f.lastActor = actorUserID
	f.lastSpaceID = spaceID
	f.lastPersonaInput = input
	return f.persona, f.personaPutErr
}

func (f *fakeSpaceService) GetWorkspaceConfig(
	_ context.Context,
	actorUserID string,
	spaceID string,
) (space.WorkspaceConfig, error) {
	f.lastActor = actorUserID
	f.lastSpaceID = spaceID
	return f.config, f.configGetErr
}

func (f *fakeSpaceService) UpdateWorkspaceConfig(
	_ context.Context,
	actorUserID string,
	spaceID string,
	secondaryFeatures []string,
) (space.WorkspaceConfig, error) {
	f.lastActor = actorUserID
	f.lastSpaceID = spaceID
	f.lastFeatures = append([]string(nil), secondaryFeatures...)
	return f.config, f.configPutErr
}

func (f *fakeSpaceService) GetFeatureData(
	_ context.Context,
	actorUserID string,
	spaceID string,
	featureCode string,
) (space.FeatureData, error) {
	f.lastActor = actorUserID
	f.lastSpaceID = spaceID
	f.lastFeatureCode = featureCode
	return f.feature, f.featureGetErr
}

func (f *fakeSpaceService) PutFeatureData(
	_ context.Context,
	actorUserID string,
	spaceID string,
	featureCode string,
	payload json.RawMessage,
) (space.FeatureData, error) {
	f.lastActor = actorUserID
	f.lastSpaceID = spaceID
	f.lastFeatureCode = featureCode
	f.lastPayload = append(json.RawMessage(nil), payload...)
	return f.feature, f.featurePutErr
}

func (f *fakeSpaceService) DeleteFeatureData(
	_ context.Context,
	actorUserID string,
	spaceID string,
	featureCode string,
) error {
	f.lastActor = actorUserID
	f.lastSpaceID = spaceID
	f.lastFeatureCode = featureCode
	return f.featureDelErr
}

func (f *fakeSpaceService) ListCuratedContent(
	_ context.Context,
	actorUserID string,
	spaceID string,
) ([]space.CuratedContent, error) {
	f.lastActor = actorUserID
	f.lastSpaceID = spaceID
	return []space.CuratedContent{}, nil
}

type decodedAPIEnvelope struct {
	Code      int             `json:"code"`
	Message   string          `json:"message"`
	Data      json.RawMessage `json:"data"`
	RequestID string          `json:"requestId"`
	Timestamp string          `json:"timestamp"`
}

func apiTestDependencies(authService AuthService, spaceService space.Service, verifier AccessTokenVerifier) APIDependencies {
	return APIDependencies{
		Auth:                authService,
		Spaces:              spaceService,
		Tickets:             &fakeWSTicketService{},
		Plans:               &fakePlanService{},
		AccessTokenVerifier: verifier,
	}
}

func apiNewTestRouter(
	t *testing.T,
	authService AuthService,
	spaceService space.Service,
	verifier AccessTokenVerifier,
) http.Handler {
	t.Helper()
	return apiNewTestRouterWithDependencies(
		t,
		apiTestDependencies(authService, spaceService, verifier),
	)
}

func apiNewTestRouterWithDependencies(t *testing.T, dependencies APIDependencies) http.Handler {
	t.Helper()
	handler, err := NewAPIRouter(dependencies)
	if err != nil {
		t.Fatalf("NewAPIRouter() error = %v", err)
	}
	return handler
}

func apiPerformRequest(
	t *testing.T,
	handler http.Handler,
	method string,
	path string,
	body string,
	token string,
	requestID string,
	extraHeaders ...map[string]string,
) *httptest.ResponseRecorder {
	t.Helper()
	req := httptest.NewRequest(method, path, bytes.NewBufferString(body))
	if body != "" {
		req.Header.Set("Content-Type", "application/json")
	}
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	if requestID != "" {
		req.Header.Set(util.RequestIDHeader, requestID)
	}
	for _, headers := range extraHeaders {
		for name, value := range headers {
			req.Header.Set(name, value)
		}
	}
	recorder := httptest.NewRecorder()
	handler.ServeHTTP(recorder, req)
	return recorder
}

func apiDecodeEnvelope(t *testing.T, recorder *httptest.ResponseRecorder) decodedAPIEnvelope {
	t.Helper()
	if got := recorder.Header().Get("Content-Type"); !strings.HasPrefix(got, "application/json") {
		t.Fatalf("Content-Type = %q, want application/json", got)
	}
	var envelope decodedAPIEnvelope
	if err := json.Unmarshal(recorder.Body.Bytes(), &envelope); err != nil {
		t.Fatalf("decode envelope: %v; body=%s", err, recorder.Body.String())
	}
	if len(envelope.Data) == 0 {
		t.Fatalf("data field is missing; body=%s", recorder.Body.String())
	}
	if envelope.RequestID == "" {
		t.Fatal("requestId is empty")
	}
	if got := recorder.Header().Get(util.RequestIDHeader); got != envelope.RequestID {
		t.Fatalf("request ID header = %q, body = %q", got, envelope.RequestID)
	}
	if _, err := time.Parse(time.RFC3339Nano, envelope.Timestamp); err != nil {
		t.Fatalf("timestamp = %q: %v", envelope.Timestamp, err)
	}
	return envelope
}

func apiAssertCode(t *testing.T, recorder *httptest.ResponseRecorder, wantStatus, wantCode int) decodedAPIEnvelope {
	t.Helper()
	if recorder.Code != wantStatus {
		t.Fatalf("status = %d, want %d; body=%s", recorder.Code, wantStatus, recorder.Body.String())
	}
	envelope := apiDecodeEnvelope(t, recorder)
	if envelope.Code != wantCode {
		t.Fatalf("code = %d, want %d; message=%q", envelope.Code, wantCode, envelope.Message)
	}
	return envelope
}

func apiTestSession() auth.SessionDTO {
	return auth.SessionDTO{
		AccessToken:          "access-token",
		RefreshToken:         "refresh-token",
		AccessTokenExpiresIn: 900,
		User: user.ProfileDTO{
			PublicID:    "usr_token",
			Username:    "demo",
			DisplayName: "Demo",
			AvatarKey:   "book",
			Grade:       "考研",
		},
	}
}

func apiTestSpace() space.Space {
	targetDate := time.Date(2026, 12, 20, 0, 0, 0, 0, time.UTC)
	return space.Space{
		ID:           "space-1",
		UserID:       "usr_token",
		Name:         "考研冲刺",
		Description:  "每日复盘",
		Goal:         "上岸",
		TemplateType: "考研",
		TargetDate:   &targetDate,
		IsActive:     true,
		CreatedAt:    time.Date(2026, 11, 21, 8, 0, 0, 0, time.UTC),
		UpdatedAt:    time.Date(2026, 11, 21, 9, 0, 0, 0, time.UTC),
	}
}

var _ AuthService = (*fakeAuthService)(nil)
var _ AccessTokenVerifier = (*fakeAccessTokenVerifier)(nil)
var _ space.Service = (*fakeSpaceService)(nil)
