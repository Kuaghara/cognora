package httptransport

import (
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/auth"
	"github.com/Kuaghara/complection/business-api/internal/observability"
	"github.com/Kuaghara/complection/business-api/internal/security"
	"github.com/Kuaghara/complection/business-api/internal/user"
)

func TestAuthPublicRoutesReturnEnvelope(t *testing.T) {
	t.Run("register", func(t *testing.T) {
		authService := &fakeAuthService{session: apiTestSession()}
		handler := apiNewTestRouter(t, authService, &fakeSpaceService{}, &fakeAccessTokenVerifier{})
		response := apiPerformRequest(
			t,
			handler,
			http.MethodPost,
			"/api/auth/register",
			`{"username":"demo","password":"secret123","displayName":"Demo","grade":"考研","deviceId":"android-1"}`,
			"",
			"req-register",
		)

		envelope := apiAssertCode(t, response, http.StatusOK, apiCodeOK)
		if envelope.RequestID != "req-register" {
			t.Fatalf("requestId = %q, want req-register", envelope.RequestID)
		}
		var session auth.SessionDTO
		if err := json.Unmarshal(envelope.Data, &session); err != nil {
			t.Fatalf("decode session: %v", err)
		}
		if session.AccessToken != "access-token" || session.User.PublicID != "usr_token" {
			t.Fatalf("unexpected session: %+v", session)
		}
		if authService.lastRegisterInput.DeviceID != "android-1" {
			t.Fatalf("deviceId = %q", authService.lastRegisterInput.DeviceID)
		}
	})

	t.Run("login", func(t *testing.T) {
		authService := &fakeAuthService{session: apiTestSession()}
		handler := apiNewTestRouter(t, authService, &fakeSpaceService{}, &fakeAccessTokenVerifier{})
		response := apiPerformRequest(
			t,
			handler,
			http.MethodPost,
			"/api/auth/login",
			`{"username":"demo","password":"secret123","deviceId":"android-1"}`,
			"",
			"",
		)

		apiAssertCode(t, response, http.StatusOK, apiCodeOK)
		if authService.lastLoginInput.Username != "demo" {
			t.Fatalf("username = %q", authService.lastLoginInput.Username)
		}
	})

	t.Run("refresh", func(t *testing.T) {
		authService := &fakeAuthService{session: apiTestSession()}
		handler := apiNewTestRouter(t, authService, &fakeSpaceService{}, &fakeAccessTokenVerifier{})
		response := apiPerformRequest(
			t,
			handler,
			http.MethodPost,
			"/api/auth/refresh",
			`{"refreshToken":"refresh-1","deviceId":"android-1"}`,
			"",
			"",
		)

		apiAssertCode(t, response, http.StatusOK, apiCodeOK)
		if authService.lastRefreshInput.DeviceID != "android-1" ||
			authService.lastRefreshInput.RefreshToken != "refresh-1" {
			t.Fatalf("refresh input = %+v", authService.lastRefreshInput)
		}
	})
}

func TestAuthJSONValidationRejectsUnknownAndUntrustedFields(t *testing.T) {
	authService := &fakeAuthService{session: apiTestSession()}
	handler := apiNewTestRouter(t, authService, &fakeSpaceService{}, &fakeAccessTokenVerifier{})
	response := apiPerformRequest(
		t,
		handler,
		http.MethodPost,
		"/api/auth/login?userId=usr_attacker",
		`{"username":"demo","password":"secret123","deviceId":"android-1","userId":"usr_attacker"}`,
		"",
		"",
	)

	apiAssertCode(t, response, http.StatusBadRequest, apiCodeInvalid)
	if authService.lastLoginInput.Username != "" {
		t.Fatal("auth service must not be called for an unknown userId field")
	}
}

func TestBearerMiddlewareAndAuthenticatedAuthRoutes(t *testing.T) {
	authService := &fakeAuthService{
		profile: user.ProfileDTO{
			PublicID:    "usr_token",
			Username:    "demo",
			DisplayName: "Updated",
			AvatarKey:   "star",
			Grade:       "考研",
		},
	}
	verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{
		UserPublicID: "usr_token",
		Username:     "demo",
	}}
	handler := apiNewTestRouter(t, authService, &fakeSpaceService{}, verifier)

	t.Run("missing token", func(t *testing.T) {
		response := apiPerformRequest(t, handler, http.MethodPost, "/api/auth/logout-all", "", "", "")
		apiAssertCode(t, response, http.StatusUnauthorized, apiCodeUnauthenticated)
	})

	t.Run("malformed token", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodPost, "/api/auth/logout-all", nil)
		req.Header.Set("Authorization", "Basic not-a-bearer-token")
		recorder := httptest.NewRecorder()
		handler.ServeHTTP(recorder, req)
		apiAssertCode(t, recorder, http.StatusUnauthorized, apiCodeUnauthenticated)
	})

	t.Run("invalid verifier", func(t *testing.T) {
		invalidVerifier := &fakeAccessTokenVerifier{err: errors.New("bad signature")}
		invalidHandler := apiNewTestRouter(t, authService, &fakeSpaceService{}, invalidVerifier)
		response := apiPerformRequest(t, invalidHandler, http.MethodPost, "/api/auth/logout-all", "", "invalid-token", "")
		apiAssertCode(t, response, http.StatusUnauthorized, apiCodeUnauthenticated)
		if invalidVerifier.lastToken != "invalid-token" {
			t.Fatalf("verified token = %q", invalidVerifier.lastToken)
		}
	})

	t.Run("logout current", func(t *testing.T) {
		response := apiPerformRequest(
			t,
			handler,
			http.MethodPost,
			"/api/auth/logout",
			`{"refreshToken":"refresh-1","deviceId":"android-1"}`,
			"access-token",
			"",
		)
		apiAssertCode(t, response, http.StatusOK, apiCodeOK)
		if authService.lastLogoutInput.RefreshToken != "refresh-1" ||
			authService.lastLogoutInput.DeviceID != "android-1" {
			t.Fatalf("logout input = %+v", authService.lastLogoutInput)
		}
	})

	t.Run("logout all", func(t *testing.T) {
		response := apiPerformRequest(t, handler, http.MethodPost, "/api/auth/logout-all", "", "access-token", "")
		apiAssertCode(t, response, http.StatusOK, apiCodeOK)
		if authService.lastActor != "usr_token" {
			t.Fatalf("actor = %q, want usr_token", authService.lastActor)
		}
	})

	t.Run("profile", func(t *testing.T) {
		response := apiPerformRequest(
			t,
			handler,
			http.MethodPatch,
			"/api/auth/profile?userId=usr_attacker",
			`{"displayName":"Updated","avatarKey":"star"}`,
			"access-token",
			"",
		)
		apiAssertCode(t, response, http.StatusOK, apiCodeOK)
		if authService.lastActor != "usr_token" {
			t.Fatalf("actor = %q, want usr_token", authService.lastActor)
		}
		if authService.lastProfileInput.DisplayName == nil || *authService.lastProfileInput.DisplayName != "Updated" {
			t.Fatalf("profile input = %+v", authService.lastProfileInput)
		}
	})
}

func TestAuthErrorMapping(t *testing.T) {
	tests := []struct {
		name       string
		method     string
		path       string
		body       string
		token      string
		configure  func(*fakeAuthService)
		wantStatus int
		wantCode   int
	}{
		{
			name:   "invalid credentials",
			method: http.MethodPost,
			path:   "/api/auth/login",
			body:   `{"username":"demo","password":"wrong","deviceId":"android-1"}`,
			configure: func(service *fakeAuthService) {
				service.loginErr = auth.ErrInvalidCredentials
			},
			wantStatus: http.StatusUnauthorized,
			wantCode:   apiCodeUnauthenticated,
		},
		{
			name:   "refresh replay",
			method: http.MethodPost,
			path:   "/api/auth/refresh",
			body:   `{"refreshToken":"refresh-1","deviceId":"android-1"}`,
			configure: func(service *fakeAuthService) {
				service.refreshErr = auth.ErrRefreshReplay
			},
			wantStatus: http.StatusUnauthorized,
			wantCode:   apiCodeRefreshReplay,
		},
		{
			name:   "username conflict",
			method: http.MethodPatch,
			path:   "/api/auth/profile",
			body:   `{"username":"taken"}`,
			token:  "access-token",
			configure: func(service *fakeAuthService) {
				service.profileErr = auth.ErrUsernameConflict
			},
			wantStatus: http.StatusBadRequest,
			wantCode:   apiCodeInvalid,
		},
	}

	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			authService := &fakeAuthService{session: apiTestSession()}
			test.configure(authService)
			verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_token"}}
			handler := apiNewTestRouter(t, authService, &fakeSpaceService{}, verifier)
			response := apiPerformRequest(t, handler, test.method, test.path, test.body, test.token, "")
			envelope := apiAssertCode(t, response, test.wantStatus, test.wantCode)
			if string(envelope.Data) != "null" {
				t.Fatalf("error data = %s, want null", envelope.Data)
			}
		})
	}
}

func TestAuthRoutesRejectWrongMethodWithEnvelope(t *testing.T) {
	handler := apiNewTestRouter(t, &fakeAuthService{}, &fakeSpaceService{}, &fakeAccessTokenVerifier{})
	response := apiPerformRequest(t, handler, http.MethodGet, "/api/auth/login", "", "", "")
	apiAssertCode(t, response, http.StatusMethodNotAllowed, apiCodeInvalid)
	if response.Header().Get("Allow") != http.MethodPost {
		t.Fatalf("Allow = %q, want POST", response.Header().Get("Allow"))
	}
}

type rejectingAuthRateLimiter struct {
	principal string
}

func (l *rejectingAuthRateLimiter) Allow(principal string) observability.RateLimitDecision {
	l.principal = principal
	return observability.RateLimitDecision{Allowed: false, RetryAfter: 2 * time.Second}
}

func TestAnonymousAuthRoutesAreRateLimitedByIP(t *testing.T) {
	tests := []struct {
		name string
		path string
		body string
	}{
		{
			name: "register",
			path: "/api/auth/register",
			body: `{"username":"demo","password":"secret123","displayName":"Demo","grade":"考研","deviceId":"android-1"}`,
		},
		{
			name: "login",
			path: "/api/auth/login",
			body: `{"username":"demo","password":"secret123","deviceId":"android-1"}`,
		},
		{
			name: "refresh",
			path: "/api/auth/refresh",
			body: `{"refreshToken":"refresh-1","deviceId":"android-1"}`,
		},
	}
	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			authService := &fakeAuthService{session: apiTestSession()}
			limiter := &rejectingAuthRateLimiter{}
			dependencies := apiTestDependencies(
				authService,
				&fakeSpaceService{},
				&fakeAccessTokenVerifier{},
			)
			dependencies.AuthRateLimiter = limiter
			handler := apiNewTestRouterWithDependencies(t, dependencies)

			response := apiPerformRequest(
				t,
				handler,
				http.MethodPost,
				test.path,
				test.body,
				"",
				"req-rate-limited",
			)

			apiAssertCode(t, response, http.StatusTooManyRequests, apiCodeRateLimited)
			if response.Header().Get("Retry-After") != "2" {
				t.Fatalf("Retry-After = %q, want 2", response.Header().Get("Retry-After"))
			}
			if limiter.principal != "anonymous:192.0.2.1" {
				t.Fatalf("rate-limit key = %q", limiter.principal)
			}
			if authService.lastRegisterInput.Username != "" ||
				authService.lastLoginInput.Username != "" ||
				authService.lastRefreshInput.RefreshToken != "" {
				t.Fatal("auth service was called despite rate limiting")
			}
		})
	}
}
