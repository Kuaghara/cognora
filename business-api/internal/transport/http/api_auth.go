package httptransport

import (
	"strings"

	"github.com/go-chi/chi/v5"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/auth"
)

type registerReq struct {
	Username    string `json:"username"`
	Password    string `json:"password"`
	DisplayName string `json:"displayName"`
	Grade       string `json:"grade"`
	DeviceID    string `json:"deviceId"`
}

type loginReq struct {
	Username string `json:"username"`
	Password string `json:"password"`
	DeviceID string `json:"deviceId"`
}

type refreshReq struct {
	RefreshToken string `json:"refreshToken"`
	DeviceID     string `json:"deviceId"`
}

type logoutReq struct {
	RefreshToken string `json:"refreshToken"`
	DeviceID     string `json:"deviceId"`
}

type updateProfileReq struct {
	Username        *string `json:"username"`
	DisplayName     *string `json:"displayName"`
	AvatarKey       *string `json:"avatarKey"`
	Grade           *string `json:"grade"`
	CurrentPassword *string `json:"currentPassword"`
	NewPassword     *string `json:"newPassword"`
}

type wsTicketReq struct {
	Purpose    string `json:"purpose"`
	ResourceID string `json:"resourceId"`
}

func (e *routeEnv) mountAuthRoutes(r chi.Router) {
	if e.deps.Auth == nil {
		return
	}
	r.Route("/auth", func(ar chi.Router) {
		ar.Group(func(pub chi.Router) {
			pub.Use(e.authRL, e.timeoutMW, e.jsonCapMW)
			pub.Post("/register", e.api.Handle(e.handleRegister))
			pub.Post("/login", e.api.Handle(e.handleLogin))
			pub.Post("/refresh", e.api.Handle(e.handleRefresh))
		})
		ar.Group(func(priv chi.Router) {
			priv.Use(e.authMW, e.genRL, e.timeoutMW, e.jsonCapMW)
			priv.Post("/logout", e.api.Handle(e.handleLogout))
			priv.Post("/logout-all", e.api.Handle(e.handleLogoutAll))
			if e.deps.User != nil {
				priv.Get("/profile", e.api.Handle(e.handleGetProfile))
			}
			priv.Patch("/profile", e.api.Handle(e.handleUpdateProfile))
			priv.Post("/ws-ticket", e.api.Handle(e.handleIssueWSTicket))
		})
	})
}

func (e *routeEnv) handleRegister(c *Context) error {
	var req registerReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	sess, err := e.deps.Auth.Register(c.Ctx(), auth.RegisterInput{
		Username:    req.Username,
		Password:    req.Password,
		DisplayName: req.DisplayName,
		Grade:       req.Grade,
		DeviceID:    req.DeviceID,
	})
	if err != nil {
		return err
	}
	return c.OK(sess)
}

func (e *routeEnv) handleLogin(c *Context) error {
	var req loginReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	sess, err := e.deps.Auth.Login(c.Ctx(), auth.LoginInput{
		Username: req.Username,
		Password: req.Password,
		DeviceID: req.DeviceID,
	})
	if err != nil {
		return err
	}
	return c.OK(sess)
}

func (e *routeEnv) handleRefresh(c *Context) error {
	var req refreshReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	sess, err := e.deps.Auth.Refresh(c.Ctx(), auth.RefreshInput{
		RefreshToken: req.RefreshToken,
		DeviceID:     req.DeviceID,
	})
	if err != nil {
		return err
	}
	return c.OK(sess)
}

func (e *routeEnv) handleLogout(c *Context) error {
	var req logoutReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	if err := e.deps.Auth.Logout(c.Ctx(), c.UserID(), auth.LogoutInput{
		RefreshToken: req.RefreshToken,
		DeviceID:     req.DeviceID,
	}); err != nil {
		return err
	}
	return c.OK(map[string]bool{"loggedOut": true})
}

func (e *routeEnv) handleLogoutAll(c *Context) error {
	if err := e.deps.Auth.LogoutAll(c.Ctx(), c.UserID()); err != nil {
		return err
	}
	return c.OK(map[string]bool{"loggedOut": true})
}

func (e *routeEnv) handleGetProfile(c *Context) error {
	prof, err := e.deps.User.GetProfile(c.Ctx(), c.UserID())
	if err != nil {
		return err
	}
	return c.OK(prof)
}

func (e *routeEnv) handleUpdateProfile(c *Context) error {
	var req updateProfileReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	prof, err := e.deps.Auth.UpdateProfile(c.Ctx(), c.UserID(), auth.UpdateProfileInput{
		Username:        req.Username,
		DisplayName:     req.DisplayName,
		AvatarKey:       req.AvatarKey,
		Grade:           req.Grade,
		CurrentPassword: req.CurrentPassword,
		NewPassword:     req.NewPassword,
	})
	if err != nil {
		return err
	}
	return c.OK(prof)
}

func (e *routeEnv) handleIssueWSTicket(c *Context) error {
	var req wsTicketReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	purpose := auth.WSPurpose(strings.ToUpper(strings.TrimSpace(req.Purpose)))
	if !purpose.Valid() {
		return apperr.Invalid("无效的 WebSocket 票据用途")
	}
	dto, err := e.deps.Auth.IssueWSTicket(c.Ctx(), c.UserID(), auth.WSTicketInput{
		Purpose:    purpose,
		ResourceID: req.ResourceID,
	})
	if err != nil {
		return err
	}
	return c.OK(dto)
}
