package space

import (
	"context"
	"errors"
	"strings"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/database"
	"github.com/Kuaghara/cognora/business-api/internal/redis"
	"github.com/Kuaghara/cognora/business-api/internal/user"
)

// Deps 聚合学习空间服务依赖。
type Deps struct {
	DB    *database.DB
	Repo  Repository
	Users user.Repository
	Cache redis.Store
	Clock cognorautil.Clock
}

// Service 编排学习空间、激活切换、20m Redis 热缓存失效与空间配置管理。
type Service struct {
	db    *database.DB
	repo  Repository
	users user.Repository
	cache redis.Store
	clock cognorautil.Clock
}

// NewService 构造学习空间领域服务。
func NewService(d Deps) *Service {
	if d.Clock == nil {
		d.Clock = cognorautil.RealClock{}
	}
	return &Service{
		db:    d.DB,
		repo:  d.Repo,
		users: d.Users,
		cache: d.Cache,
		clock: d.Clock,
	}
}

func (s *Service) runTx(ctx context.Context, fn func(context.Context) error) error {
	if s.db != nil {
		return s.db.InTx(ctx, fn)
	}
	return fn(ctx)
}

func (s *Service) invalidateCache(ctx context.Context, actorPublicID string) {
	if s.cache != nil && actorPublicID != "" {
		_ = s.cache.DelUserSpace(ctx, actorPublicID)
	}
}

func (s *Service) resolveUser(ctx context.Context, actorPublicID string) (user.User, error) {
	pid := strings.TrimSpace(actorPublicID)
	if pid == "" {
		return user.User{}, apperr.ErrUnauthenticated
	}
	u, err := s.users.FindByPublicID(ctx, pid)
	if errors.Is(err, apperr.ErrNotFound) {
		return user.User{}, apperr.ErrUnauthenticated
	}
	return u, err
}

// Templates 返回公开教育模板目录。
func (s *Service) Templates() []TemplateInfo { return TemplateCatalog() }

// List 返回用户全部未删除学习空间。
func (s *Service) List(ctx context.Context, actorPublicID string) ([]Space, error) {
	u, err := s.resolveUser(ctx, actorPublicID)
	if err != nil {
		return nil, err
	}
	items, err := s.repo.ListByUser(ctx, u.ID)
	if err != nil {
		return nil, err
	}
	for i := range items {
		items[i].UserPublicID = u.PublicID
	}
	return items, nil
}

// Current 返回当前激活空间；无激活空间返回 4091。
func (s *Service) Current(ctx context.Context, actorPublicID string) (Space, error) {
	u, err := s.resolveUser(ctx, actorPublicID)
	if err != nil {
		return Space{}, err
	}
	sp, err := s.repo.FindActive(ctx, u.ID)
	if errors.Is(err, apperr.ErrNotFound) {
		return Space{}, ErrNoActive
	}
	if err != nil {
		return Space{}, err
	}
	sp.UserPublicID = u.PublicID
	return sp, nil
}

// GetCurrentCached 优先读取 20m Redis 当前空间与助教人设热缓存，未命中回源 MySQL。
func (s *Service) GetCurrentCached(
	ctx context.Context,
	actorPublicID string,
) (redis.UserSpaceCache, error) {
	pid := strings.TrimSpace(actorPublicID)
	if pid == "" {
		return redis.UserSpaceCache{}, apperr.ErrUnauthenticated
	}
	if s.cache != nil {
		if cached, hit, err := s.cache.GetUserSpace(ctx, pid); err == nil && hit {
			return cached, nil
		}
	}
	sp, err := s.Current(ctx, pid)
	if err != nil {
		return redis.UserSpaceCache{}, err
	}
	persona := defaultPersona(sp.UserID, sp.ID)
	if stored, found, pErr := s.repo.GetPersona(ctx, sp.UserID, sp.ID); pErr == nil && found {
		persona = stored
	}
	val := redis.UserSpaceCache{
		UserID:          sp.UserID,
		SpaceID:         sp.ID,
		SpacePublicID:   sp.PublicID,
		Name:            sp.Name,
		Description:     sp.Description,
		TemplateType:    sp.TemplateType,
		Goal:            sp.Goal,
		AssistantName:   persona.AssistantName,
		AssistantAvatar: persona.AvatarKey,
		AssistantBio:    persona.Bio,
	}
	if !sp.CreatedAt.IsZero() {
		val.CreatedAt = sp.CreatedAt.UTC().Format(time.RFC3339)
	}
	if !sp.UpdatedAt.IsZero() {
		val.UpdatedAt = sp.UpdatedAt.UTC().Format(time.RFC3339)
	}
	if sp.TargetDate != nil {
		val.TargetDate = sp.TargetDate.UTC().Format("2006-01-02")
	}
	if s.cache != nil {
		_ = s.cache.SetUserSpace(ctx, pid, val)
	}
	return val, nil
}

// ResolveSpace 校验空间归属；spacePublicID 为空时解析当前激活空间（无则返回 4091）。
func (s *Service) ResolveSpace(
	ctx context.Context,
	actorPublicID, spacePublicID string,
) (ResolvedSpace, error) {
	u, err := s.resolveUser(ctx, actorPublicID)
	if err != nil {
		return ResolvedSpace{}, err
	}
	sid := strings.TrimSpace(spacePublicID)
	var sp Space
	if sid == "" {
		sp, err = s.repo.FindActive(ctx, u.ID)
		if errors.Is(err, apperr.ErrNotFound) {
			return ResolvedSpace{}, ErrNoActive
		}
	} else {
		sp, err = s.repo.FindByPublicID(ctx, u.ID, sid, false)
		if errors.Is(err, apperr.ErrNotFound) {
			return ResolvedSpace{}, ErrNotFound
		}
	}
	if err != nil {
		return ResolvedSpace{}, err
	}
	return ResolvedSpace{
		UserID:        u.ID,
		SpaceID:       sp.ID,
		UserPublicID:  u.PublicID,
		SpacePublicID: sp.PublicID,
		Name:          sp.Name,
		TemplateType:  sp.TemplateType,
		Goal:          sp.Goal,
		TargetDate:    sp.TargetDate,
		IsActive:      sp.IsActive,
	}, nil
}

// ResolveActiveSpaceID 满足 auth.SpaceResolver，优先走 20m Redis 热缓存返回当前激活空间 publicId。
func (s *Service) ResolveActiveSpaceID(ctx context.Context, actorPublicID string) (string, error) {
	cached, err := s.GetCurrentCached(ctx, actorPublicID)
	if err != nil {
		return "", err
	}
	return cached.SpacePublicID, nil
}

// CreateAndActivate 在单事务内取消原激活空间并创建激活新空间，提交后失效热缓存。
func (s *Service) CreateAndActivate(
	ctx context.Context,
	actorPublicID string,
	in CreateInput,
) (Space, error) {
	u, err := s.resolveUser(ctx, actorPublicID)
	if err != nil {
		return Space{}, err
	}
	tpl := NormalizeTemplate(in.TemplateType, in.Name)
	name := strings.TrimSpace(in.Name)
	if name == "" {
		name = DefaultTemplateName(tpl)
	}
	goal := strings.TrimSpace(in.Goal)
	desc := strings.TrimSpace(in.Description)
	if err := validateSpaceFields(name, goal, desc); err != nil {
		return Space{}, err
	}
	now := s.clock.Now().UTC()
	var created Space
	err = s.runTx(ctx, func(txCtx context.Context) error {
		if deactErr := s.repo.DeactivateAll(txCtx, u.ID, now); deactErr != nil {
			return deactErr
		}
		item, createErr := s.repo.Create(txCtx, Space{
			PublicID:     cognorautil.NewPublicID(),
			UserID:       u.ID,
			UserPublicID: u.PublicID,
			Name:         name,
			TemplateType: tpl,
			Goal:         goal,
			TargetDate:   normalizeDate(in.TargetDate),
			Description:  desc,
			IsActive:     true,
			CreatedAt:    now,
			UpdatedAt:    now,
		})
		if createErr != nil {
			return createErr
		}
		created = item
		return nil
	})
	if errors.Is(err, apperr.ErrDuplicate) {
		return Space{}, apperr.RunConflict("空间激活状态发生并发冲突，请重试")
	}
	if err != nil {
		return Space{}, err
	}
	s.invalidateCache(ctx, u.PublicID)
	return created, nil
}

// Update 增量修改空间信息，支持 ClearTargetDate 清空倒计时，更新后失效热缓存。
func (s *Service) Update(
	ctx context.Context,
	actorPublicID, spacePublicID string,
	in UpdateInput,
) (Space, error) {
	u, err := s.resolveUser(ctx, actorPublicID)
	if err != nil {
		return Space{}, err
	}
	sid := strings.TrimSpace(spacePublicID)
	if sid == "" {
		return Space{}, apperr.Invalid("空间标识不能为空")
	}
	now := s.clock.Now().UTC()
	var updated Space
	err = s.runTx(ctx, func(txCtx context.Context) error {
		sp, findErr := s.repo.FindByPublicID(txCtx, u.ID, sid, true)
		if errors.Is(findErr, apperr.ErrNotFound) {
			return ErrNotFound
		}
		if findErr != nil {
			return findErr
		}
		if valErr := applySpaceUpdate(&sp, in, now); valErr != nil {
			return valErr
		}
		if upErr := s.repo.Update(txCtx, sp); upErr != nil {
			return upErr
		}
		sp.UserPublicID = u.PublicID
		updated = sp
		return nil
	})
	if err != nil {
		return Space{}, err
	}
	s.invalidateCache(ctx, u.PublicID)
	return updated, nil
}

// SoftDelete 软删除空间并清除激活态及 Redis 热缓存。
func (s *Service) SoftDelete(ctx context.Context, actorPublicID, spacePublicID string) error {
	u, err := s.resolveUser(ctx, actorPublicID)
	if err != nil {
		return err
	}
	now := s.clock.Now().UTC()
	err = s.runTx(ctx, func(txCtx context.Context) error {
		sp, findErr := s.repo.FindByPublicID(txCtx, u.ID, strings.TrimSpace(spacePublicID), true)
		if errors.Is(findErr, apperr.ErrNotFound) {
			return ErrNotFound
		}
		if findErr != nil {
			return findErr
		}
		return s.repo.SoftDelete(txCtx, u.ID, sp.ID, now)
	})
	if err != nil {
		return err
	}
	s.invalidateCache(ctx, u.PublicID)
	return nil
}

// Activate 在单事务内切换当前激活空间，保障每用户最多一个激活空间并失效热缓存。
func (s *Service) Activate(ctx context.Context, actorPublicID, spacePublicID string) (Space, error) {
	u, err := s.resolveUser(ctx, actorPublicID)
	if err != nil {
		return Space{}, err
	}
	now := s.clock.Now().UTC()
	var activated Space
	err = s.runTx(ctx, func(txCtx context.Context) error {
		sp, findErr := s.repo.FindByPublicID(txCtx, u.ID, strings.TrimSpace(spacePublicID), true)
		if errors.Is(findErr, apperr.ErrNotFound) {
			return ErrNotFound
		}
		if findErr != nil {
			return findErr
		}
		if deactErr := s.repo.DeactivateAll(txCtx, u.ID, now); deactErr != nil {
			return deactErr
		}
		if actErr := s.repo.SetActive(txCtx, u.ID, sp.ID, now); actErr != nil {
			return actErr
		}
		sp.IsActive = true
		sp.UpdatedAt = now
		sp.UserPublicID = u.PublicID
		activated = sp
		return nil
	})
	if errors.Is(err, apperr.ErrDuplicate) {
		return Space{}, apperr.RunConflict("空间激活状态发生并发冲突，请重试")
	}
	if err != nil {
		return Space{}, err
	}
	s.invalidateCache(ctx, u.PublicID)
	return activated, nil
}

// ClearCountdown 清空指定空间的考试倒计时目标日期。
func (s *Service) ClearCountdown(
	ctx context.Context,
	actorPublicID, spacePublicID string,
) (Space, error) {
	return s.Update(ctx, actorPublicID, spacePublicID, UpdateInput{ClearTargetDate: true})
}

// UpdateTargetDate 更新或清空考试目标日期（供 HTTP 与反向工具 target_date_update 复用）。
func (s *Service) UpdateTargetDate(
	ctx context.Context,
	actorPublicID, spacePublicID string,
	targetDate *time.Time,
) (Space, error) {
	if strings.TrimSpace(spacePublicID) == "" {
		res, err := s.ResolveSpace(ctx, actorPublicID, "")
		if err != nil {
			return Space{}, err
		}
		spacePublicID = res.SpacePublicID
	}
	if targetDate == nil {
		return s.ClearCountdown(ctx, actorPublicID, spacePublicID)
	}
	return s.Update(ctx, actorPublicID, spacePublicID, UpdateInput{TargetDate: targetDate})
}
