package user

import (
	"context"
	"errors"
	"strings"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

// Service 提供用户资料读取、更新与对外身份解析能力。
type Service struct {
	repo  Repository
	clock cognorautil.Clock
}

// NewService 构造用户领域服务。
func NewService(repo Repository, clock cognorautil.Clock) *Service {
	if clock == nil {
		clock = cognorautil.RealClock{}
	}
	return &Service{repo: repo, clock: clock}
}

// ResolveActorID 将 Bearer JWT 中的用户 publicId 解析为内部数据库主键。
func (s *Service) ResolveActorID(ctx context.Context, actorPublicID string) (uint64, error) {
	pid := strings.TrimSpace(actorPublicID)
	if pid == "" {
		return 0, apperr.ErrUnauthenticated
	}
	u, err := s.repo.FindByPublicID(ctx, pid)
	if errors.Is(err, apperr.ErrNotFound) {
		return 0, ErrNotFound
	}
	if err != nil {
		return 0, err
	}
	return u.ID, nil
}

// GetProfile 返回已登录用户的精简资料视图。
func (s *Service) GetProfile(ctx context.Context, actorPublicID string) (Profile, error) {
	pid := strings.TrimSpace(actorPublicID)
	if pid == "" {
		return Profile{}, apperr.ErrUnauthenticated
	}
	u, err := s.repo.FindByPublicID(ctx, pid)
	if errors.Is(err, apperr.ErrNotFound) {
		return Profile{}, ErrNotFound
	}
	if err != nil {
		return Profile{}, err
	}
	return u.ToProfile(), nil
}

// UpdateProfile 增量更新用户昵称、头像、年级或用户名。
func (s *Service) UpdateProfile(
	ctx context.Context,
	actorPublicID string,
	patch Patch,
) (Profile, error) {
	pid := strings.TrimSpace(actorPublicID)
	if pid == "" {
		return Profile{}, apperr.ErrUnauthenticated
	}
	clean, err := NormalizePatch(patch)
	if err != nil {
		return Profile{}, err
	}
	existing, err := s.repo.FindByPublicID(ctx, pid)
	if errors.Is(err, apperr.ErrNotFound) {
		return Profile{}, ErrNotFound
	}
	if err != nil {
		return Profile{}, err
	}
	updated, err := s.repo.UpdateProfile(ctx, existing.ID, clean, s.clock.Now().UTC())
	if errors.Is(err, apperr.ErrDuplicate) {
		return Profile{}, ErrUsernameTaken
	}
	if errors.Is(err, apperr.ErrNotFound) {
		return Profile{}, ErrNotFound
	}
	if err != nil {
		return Profile{}, err
	}
	return updated.ToProfile(), nil
}
