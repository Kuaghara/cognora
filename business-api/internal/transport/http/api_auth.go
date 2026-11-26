package httptransport

import (
	"net/http"

	"github.com/Kuaghara/complection/business-api/internal/auth"
)

type registerRequest struct {
	Username    string `json:"username"`
	Password    string `json:"password"`
	DisplayName string `json:"displayName"`
	Grade       string `json:"grade"`
	DeviceID    string `json:"deviceId"`
}

type loginRequest struct {
	Username string `json:"username"`
	Password string `json:"password"`
	DeviceID string `json:"deviceId"`
}

type refreshRequest struct {
	RefreshToken string `json:"refreshToken"`
	DeviceID     string `json:"deviceId"`
}

type logoutRequest struct {
	RefreshToken string `json:"refreshToken"`
	DeviceID     string `json:"deviceId"`
}

type updateProfileRequest struct {
	Username        *string `json:"username"`
	DisplayName     *string `json:"displayName"`
	AvatarKey       *string `json:"avatarKey"`
	Grade           *string `json:"grade"`
	CurrentPassword *string `json:"currentPassword"`
	NewPassword     *string `json:"newPassword"`
}

func (a *API) handleRegister(w http.ResponseWriter, r *http.Request) {
	var payload registerRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteError(w, r, err)
		return
	}
	if !apiRequireStrings(payload.Username, payload.Password, payload.DeviceID) {
		apiWriteError(w, r, errInvalidRequest)
		return
	}

	session, err := a.auth.Register(r.Context(), auth.RegisterInput{
		Username:    payload.Username,
		Password:    payload.Password,
		DisplayName: payload.DisplayName,
		Grade:       payload.Grade,
		DeviceID:    payload.DeviceID,
	})
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, session)
}

func (a *API) handleLogin(w http.ResponseWriter, r *http.Request) {
	var payload loginRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteError(w, r, err)
		return
	}
	if !apiRequireStrings(payload.Username, payload.Password, payload.DeviceID) {
		apiWriteError(w, r, errInvalidRequest)
		return
	}

	session, err := a.auth.Login(r.Context(), auth.LoginInput{
		Username: payload.Username,
		Password: payload.Password,
		DeviceID: payload.DeviceID,
	})
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, session)
}

func (a *API) handleRefresh(w http.ResponseWriter, r *http.Request) {
	var payload refreshRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteError(w, r, err)
		return
	}
	if !apiRequireStrings(payload.RefreshToken, payload.DeviceID) {
		apiWriteError(w, r, errInvalidRequest)
		return
	}

	session, err := a.auth.Refresh(r.Context(), auth.RefreshInput{
		RefreshToken: payload.RefreshToken,
		DeviceID:     payload.DeviceID,
	})
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, session)
}

func (a *API) handleLogout(w http.ResponseWriter, r *http.Request) {
	userPublicID, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	var payload logoutRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteError(w, r, err)
		return
	}
	if !apiRequireStrings(payload.RefreshToken, payload.DeviceID) {
		apiWriteError(w, r, errInvalidRequest)
		return
	}

	if err := a.auth.LogoutCurrent(r.Context(), auth.LogoutCurrentInput{
		UserPublicID: userPublicID,
		RefreshToken: payload.RefreshToken,
		DeviceID:     payload.DeviceID,
	}); err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, map[string]bool{"revoked": true})
}

func (a *API) handleLogoutAll(w http.ResponseWriter, r *http.Request) {
	userPublicID, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	if err := a.auth.LogoutAll(r.Context(), userPublicID); err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, map[string]bool{"revoked": true})
}

func (a *API) handleUpdateProfile(w http.ResponseWriter, r *http.Request) {
	userPublicID, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	var payload updateProfileRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteError(w, r, err)
		return
	}
	if payload.Username == nil &&
		payload.DisplayName == nil &&
		payload.AvatarKey == nil &&
		payload.Grade == nil &&
		payload.CurrentPassword == nil &&
		payload.NewPassword == nil {
		apiWriteError(w, r, errInvalidRequest)
		return
	}

	profile, err := a.auth.UpdateProfile(r.Context(), userPublicID, auth.UpdateProfileInput{
		Username:        payload.Username,
		DisplayName:     payload.DisplayName,
		AvatarKey:       payload.AvatarKey,
		Grade:           payload.Grade,
		CurrentPassword: payload.CurrentPassword,
		NewPassword:     payload.NewPassword,
	})
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, profile)
}
