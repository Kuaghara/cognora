package auth

import (
	"context"
	"errors"
	"strings"
	"unicode/utf8"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/redis"
	"github.com/Kuaghara/cognora/business-api/internal/security"
	"github.com/Kuaghara/cognora/business-api/internal/user"
)

// UpdateProfile 增量修改用户资料或密码；改密必须校验旧密码并在同事务内撤销全部设备会话。
func (s *Service) UpdateProfile(
	ctx context.Context,
	actorPublicID string,
	in UpdateProfileInput,
) (user.Profile, error) {
	u, err := s.users.FindByPublicID(ctx, strings.TrimSpace(actorPublicID))
	if errors.Is(err, apperr.ErrNotFound) {
		return user.Profile{}, apperr.ErrUnauthenticated
	}
	if err != nil {
		return user.Profile{}, err
	}

	patch, hasProfile, newHash, err := s.prepareProfileUpdate(u.PasswordHash, in)
	if err != nil {
		return user.Profile{}, err
	}

	now := s.clock.Now().UTC()
	updated := u
	err = s.runTx(ctx, func(txCtx context.Context) error {
		if hasProfile {
			nextUser, upErr := s.users.UpdateProfile(txCtx, u.ID, patch, now)
			if upErr != nil {
				return upErr
			}
			updated = nextUser
		}
		if newHash != "" {
			if pwErr := s.users.UpdatePassword(txCtx, u.ID, newHash, now); pwErr != nil {
				return pwErr
			}
			return s.tokens.RevokeAllTokens(txCtx, u.ID, now)
		}
		return nil
	})
	if errors.Is(err, apperr.ErrDuplicate) {
		return user.Profile{}, user.ErrUsernameTaken
	}
	if err != nil {
		return user.Profile{}, err
	}
	return updated.ToProfile(), nil
}

func (s *Service) prepareProfileUpdate(
	curHash string,
	in UpdateProfileInput,
) (user.Patch, bool, string, error) {
	hasProfile := in.Username != nil || in.DisplayName != nil || in.AvatarKey != nil || in.Grade != nil
	hasPassword := in.NewPassword != nil || in.CurrentPassword != nil
	if !hasProfile && !hasPassword {
		return user.Patch{}, false, "", apperr.Invalid("未提供任何需要更新的字段")
	}

	var patch user.Patch
	if hasProfile {
		clean, err := user.NormalizePatch(user.Patch{
			Username:    in.Username,
			DisplayName: in.DisplayName,
			AvatarKey:   in.AvatarKey,
			Grade:       in.Grade,
		})
		if err != nil {
			return user.Patch{}, false, "", err
		}
		patch = clean
	}
	if !hasPassword {
		return patch, hasProfile, "", nil
	}
	if in.CurrentPassword == nil || in.NewPassword == nil {
		return user.Patch{}, false, "", apperr.Invalid("修改密码必须同时提供当前密码和新密码")
	}
	if err := security.CheckPassword(curHash, *in.CurrentPassword); err != nil {
		return user.Patch{}, false, "", apperr.Unauthenticated("当前密码不正确")
	}
	if err := validatePassword(*in.NewPassword); err != nil {
		return user.Patch{}, false, "", err
	}
	hashed, err := security.HashPassword(*in.NewPassword)
	if err != nil {
		return user.Patch{}, false, "", apperr.Invalid("新密码格式不合法")
	}
	return patch, hasProfile, hashed, nil
}

// IssueWSTicket 签发 60s 有效的 Redis 一次性 WebSocket 票据（仅存哈希，消费侧用 GETDEL）。
func (s *Service) IssueWSTicket(
	ctx context.Context,
	actorPublicID string,
	in WSTicketInput,
) (WSTicketDTO, error) {
	pid := strings.TrimSpace(actorPublicID)
	if pid == "" {
		return WSTicketDTO{}, apperr.ErrUnauthenticated
	}
	purpose := WSPurpose(strings.ToUpper(strings.TrimSpace(string(in.Purpose))))
	if !purpose.Valid() {
		return WSTicketDTO{}, apperr.Invalid("WebSocket 票据用途不合法")
	}
	resID := strings.TrimSpace(in.ResourceID)
	if utf8.RuneCountInString(resID) > MaxResourceRunes {
		return WSTicketDTO{}, apperr.Invalid("资源标识长度超限")
	}
	if s.spaces == nil || s.redis == nil {
		return WSTicketDTO{}, apperr.Internal(errors.New("ws ticket dependencies not configured"))
	}
	spaceID, err := s.spaces.ResolveActiveSpaceID(ctx, pid)
	if err != nil {
		return WSTicketDTO{}, err
	}
	raw, hash, err := security.GenerateRefreshToken()
	if err != nil {
		return WSTicketDTO{}, apperr.Internal(err)
	}
	payload := redis.WSTicket{
		UserID:     pid,
		SpaceID:    spaceID,
		Purpose:    string(purpose),
		ResourceID: resID,
	}
	if err := s.redis.IssueWSTicket(ctx, hash, payload); err != nil {
		return WSTicketDTO{}, apperr.Internal(err)
	}
	return WSTicketDTO{
		Ticket:    raw,
		ExpiresAt: s.clock.Now().UTC().Add(s.wsTicketTTL),
	}, nil
}
