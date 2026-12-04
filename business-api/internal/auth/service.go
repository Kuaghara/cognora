package auth

import (
	"context"
	"errors"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/database"
	"github.com/Kuaghara/cognora/business-api/internal/redis"
	"github.com/Kuaghara/cognora/business-api/internal/security"
	"github.com/Kuaghara/cognora/business-api/internal/user"
)

// Deps 聚合认证领域服务依赖（超过 3 项统一通过 Deps 结构体注入）。
type Deps struct {
	DB          *database.DB
	Users       user.Repository
	Tokens      Repository
	Redis       redis.Store
	Spaces      SpaceResolver
	Signer      *security.AccessSigner
	AccessTTL   time.Duration
	RefreshTTL  time.Duration
	WSTicketTTL time.Duration
	Clock       cognorautil.Clock
}

// Service 编排认证会话、刷新家族防重放、资料改密与一次性 Redis WS 票据。
type Service struct {
	db          *database.DB
	users       user.Repository
	tokens      Repository
	redis       redis.Store
	spaces      SpaceResolver
	signer      *security.AccessSigner
	accessTTL   time.Duration
	refreshTTL  time.Duration
	wsTicketTTL time.Duration
	clock       cognorautil.Clock
}

// NewService 构造认证领域服务。
func NewService(d Deps) *Service {
	if d.AccessTTL <= 0 {
		d.AccessTTL = defaultAccessTTL
	}
	if d.RefreshTTL <= 0 {
		d.RefreshTTL = defaultRefreshTTL
	}
	if d.WSTicketTTL <= 0 {
		d.WSTicketTTL = defaultTicketTTL
	}
	if d.Clock == nil {
		d.Clock = cognorautil.RealClock{}
	}
	return &Service{
		db:          d.DB,
		users:       d.Users,
		tokens:      d.Tokens,
		redis:       d.Redis,
		spaces:      d.Spaces,
		signer:      d.Signer,
		accessTTL:   d.AccessTTL,
		refreshTTL:  d.RefreshTTL,
		wsTicketTTL: d.WSTicketTTL,
		clock:       d.Clock,
	}
}

func (s *Service) runTx(ctx context.Context, fn func(context.Context) error) error {
	if s.db != nil {
		return s.db.InTx(ctx, fn)
	}
	return fn(ctx)
}

// ResolveActorID 将对外用户 publicId 解析为内部数据库主键。
func (s *Service) ResolveActorID(ctx context.Context, actorPublicID string) (uint64, error) {
	pid := strings.TrimSpace(actorPublicID)
	if pid == "" {
		return 0, apperr.ErrUnauthenticated
	}
	u, err := s.users.FindByPublicID(ctx, pid)
	if errors.Is(err, apperr.ErrNotFound) {
		return 0, apperr.ErrUnauthenticated
	}
	if err != nil {
		return 0, err
	}
	return u.ID, nil
}

// Register 校验并创建用户，在同一本地事务内签发首个设备刷新令牌。
func (s *Service) Register(ctx context.Context, in RegisterInput) (Session, error) {
	username := user.NormalizeUsername(in.Username)
	if err := user.ValidateUsername(username); err != nil {
		return Session{}, err
	}
	if err := validatePassword(in.Password); err != nil {
		return Session{}, err
	}
	deviceID, err := normalizeDeviceID(in.DeviceID)
	if err != nil {
		return Session{}, err
	}
	display := strings.TrimSpace(in.DisplayName)
	if utf8.RuneCountInString(display) > user.MaxDisplayRunes {
		return Session{}, apperr.Invalid("昵称不能超过 64 个字符")
	}
	grade := strings.TrimSpace(in.Grade)
	if utf8.RuneCountInString(grade) > user.MaxGradeRunes {
		return Session{}, apperr.Invalid("年级不能超过 32 个字符")
	}
	hash, err := security.HashPassword(in.Password)
	if err != nil {
		return Session{}, apperr.Invalid("密码格式不合法")
	}
	rawRefresh, refreshHash, err := security.GenerateRefreshToken()
	if err != nil {
		return Session{}, apperr.Internal(err)
	}

	now := s.clock.Now().UTC()
	account := user.User{
		PublicID:     cognorautil.NewPublicID(),
		Username:     username,
		PasswordHash: hash,
		DisplayName:  display,
		AvatarKey:    user.DefaultAvatarKey,
		Grade:        grade,
		CreatedAt:    now,
		UpdatedAt:    now,
	}
	var created user.User
	err = s.runTx(ctx, func(txCtx context.Context) error {
		u, createErr := s.users.Create(txCtx, account)
		if createErr != nil {
			return createErr
		}
		created = u
		_, tokErr := s.tokens.CreateToken(txCtx, RefreshToken{
			UserID:    u.ID,
			DeviceID:  deviceID,
			FamilyID:  cognorautil.NewPublicID(),
			TokenHash: refreshHash,
			ExpiresAt: now.Add(s.refreshTTL),
			CreatedAt: now,
		})
		return tokErr
	})
	if errors.Is(err, apperr.ErrDuplicate) {
		return Session{}, user.ErrUsernameTaken
	}
	if err != nil {
		return Session{}, err
	}
	return s.buildSession(created, rawRefresh)
}

// Login 校验账号密码并为当前设备建立新的刷新家族。
func (s *Service) Login(ctx context.Context, in LoginInput) (Session, error) {
	username := user.NormalizeUsername(in.Username)
	deviceID, err := normalizeDeviceID(in.DeviceID)
	if err != nil {
		return Session{}, err
	}
	if username == "" || in.Password == "" {
		return Session{}, ErrInvalidCreds
	}
	u, err := s.users.FindByUsername(ctx, username)
	if errors.Is(err, apperr.ErrNotFound) {
		return Session{}, ErrInvalidCreds
	}
	if err != nil {
		return Session{}, err
	}
	if err := security.CheckPassword(u.PasswordHash, in.Password); err != nil {
		return Session{}, ErrInvalidCreds
	}
	rawRefresh, refreshHash, err := security.GenerateRefreshToken()
	if err != nil {
		return Session{}, apperr.Internal(err)
	}
	now := s.clock.Now().UTC()
	if _, err := s.tokens.CreateToken(ctx, RefreshToken{
		UserID:    u.ID,
		DeviceID:  deviceID,
		FamilyID:  cognorautil.NewPublicID(),
		TokenHash: refreshHash,
		ExpiresAt: now.Add(s.refreshTTL),
		CreatedAt: now,
	}); err != nil {
		return Session{}, err
	}
	return s.buildSession(u, rawRefresh)
}

// Refresh 在单事务行锁内轮换刷新令牌；若旧令牌被重放则提交整族撤销并返回 4011。
func (s *Service) Refresh(ctx context.Context, in RefreshInput) (Session, error) {
	rawTok := strings.TrimSpace(in.RefreshToken)
	deviceID, err := normalizeDeviceID(in.DeviceID)
	if err != nil || rawTok == "" {
		return Session{}, apperr.ErrUnauthenticated
	}
	rawNext, nextHash, err := security.GenerateRefreshToken()
	if err != nil {
		return Session{}, apperr.Internal(err)
	}

	now := s.clock.Now().UTC()
	var (
		account  user.User
		replayed bool
	)
	txErr := s.runTx(ctx, func(txCtx context.Context) error {
		cur, lockErr := s.tokens.LockTokenByHash(txCtx, cognorautil.SHA256Hex(rawTok))
		if errors.Is(lockErr, apperr.ErrNotFound) {
			return apperr.ErrUnauthenticated
		}
		if lockErr != nil {
			return lockErr
		}
		// 检测到已轮换或已撤销令牌再次出现：必须在事务提交中保留整族撤销记录，再返回 4011。
		if cur.RotatedTo != nil || cur.RevokedAt != nil {
			replayed = true
			return s.tokens.RevokeFamily(txCtx, cur.FamilyID, now)
		}
		if cur.DeviceID != deviceID || !now.Before(cur.ExpiresAt) {
			return apperr.ErrUnauthenticated
		}
		u, findErr := s.users.FindByID(txCtx, cur.UserID)
		if errors.Is(findErr, apperr.ErrNotFound) {
			return apperr.ErrUnauthenticated
		}
		if findErr != nil {
			return findErr
		}
		account = u
		rotFrom := cur.ID
		nextRec, createErr := s.tokens.CreateToken(txCtx, RefreshToken{
			UserID:      cur.UserID,
			DeviceID:    cur.DeviceID,
			FamilyID:    cur.FamilyID,
			TokenHash:   nextHash,
			RotatedFrom: &rotFrom,
			ExpiresAt:   now.Add(s.refreshTTL),
			CreatedAt:   now,
		})
		if createErr != nil {
			return createErr
		}
		return s.tokens.MarkRotated(txCtx, cur.ID, nextRec.ID, now)
	})
	if txErr != nil {
		return Session{}, txErr
	}
	if replayed {
		return Session{}, ErrTokenReplayed.WithCause(errTokenReplayed)
	}
	return s.buildSession(account, rawNext)
}

// Logout 注销当前设备所属刷新家族；令牌不存在时幂等成功，跨用户/跨设备不执行误撤。
func (s *Service) Logout(ctx context.Context, actorPublicID string, in LogoutInput) error {
	userID, err := s.ResolveActorID(ctx, actorPublicID)
	if err != nil {
		return err
	}
	deviceID, err := normalizeDeviceID(in.DeviceID)
	if err != nil || strings.TrimSpace(in.RefreshToken) == "" {
		return apperr.Invalid("刷新令牌和设备标识不能为空")
	}
	now := s.clock.Now().UTC()
	return s.runTx(ctx, func(txCtx context.Context) error {
		cur, lockErr := s.tokens.LockTokenByHash(txCtx, cognorautil.SHA256Hex(strings.TrimSpace(in.RefreshToken)))
		if errors.Is(lockErr, apperr.ErrNotFound) {
			return nil
		}
		if lockErr != nil {
			return lockErr
		}
		if cur.UserID != userID || cur.DeviceID != deviceID {
			return apperr.ErrForbidden
		}
		return s.tokens.RevokeFamily(txCtx, cur.FamilyID, now)
	})
}

// LogoutAll 撤销当前用户的全部设备刷新令牌。
func (s *Service) LogoutAll(ctx context.Context, actorPublicID string) error {
	userID, err := s.ResolveActorID(ctx, actorPublicID)
	if err != nil {
		return err
	}
	return s.tokens.RevokeAllTokens(ctx, userID, s.clock.Now().UTC())
}

func (s *Service) buildSession(account user.User, rawRefresh string) (Session, error) {
	access, err := s.signer.SignAccess(account.PublicID)
	if err != nil {
		return Session{}, apperr.Internal(err)
	}
	return Session{
		AccessToken:          access,
		RefreshToken:         rawRefresh,
		AccessTokenExpiresIn: int64(s.accessTTL / time.Second),
		User:                 account.ToProfile(),
	}, nil
}
