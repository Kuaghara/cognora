package assistant

import (
	"context"
	"errors"
	"log/slog"
	"strings"
	"unicode/utf8"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/database"
	"github.com/Kuaghara/cognora/business-api/internal/redis"
)

// Deps 聚合助学团领域服务的全部外部依赖（超过 3 项统一通过结构体注入）。
type Deps struct {
	DB     *database.DB
	Repo   Repository
	Spaces SpaceContextLoader
	Plans  PlanApprover
	AI     ai.Service
	Cache  redis.Store
	Runs   *RunManager
	Cfg    StreamCfg
	Clock  cognorautil.Clock
	Logger *slog.Logger
}

// Service 编排助学团会话管理、Cache-Aside 上下文缓存、解耦流式执行与单事务审批。
type Service struct {
	db     *database.DB
	repo   Repository
	spaces SpaceContextLoader
	plans  PlanApprover
	ai     ai.Service
	cache  redis.Store
	runs   *RunManager
	cfg    StreamCfg
	clock  cognorautil.Clock
	logger *slog.Logger
}

// NewService 构造助学团领域服务。
func NewService(d Deps) *Service {
	cfg := d.Cfg.WithDefaults()
	clk := d.Clock
	if clk == nil {
		clk = cognorautil.RealClock{}
	}
	logger := d.Logger
	if logger == nil {
		logger = slog.Default()
	}
	runs := d.Runs
	if runs == nil {
		runs = NewRunManager(cfg, clk, logger)
	}
	return &Service{
		db:     d.DB,
		repo:   d.Repo,
		spaces: d.Spaces,
		plans:  d.Plans,
		ai:     d.AI,
		cache:  d.Cache,
		runs:   runs,
		cfg:    cfg,
		clock:  clk,
		logger: logger,
	}
}

// RunManager 返回底层后台运行管理器，便于 composition 与测试检查运行指标。
func (s *Service) RunManager() *RunManager { return s.runs }

func (s *Service) runTx(ctx context.Context, fn func(context.Context) error) error {
	if s.db != nil {
		return s.db.InTx(ctx, fn)
	}
	return fn(ctx)
}

func (s *Service) invalidateConvCtx(ctx context.Context, convID string) {
	if s.cache != nil && convID != "" {
		_ = s.cache.DelConvCtx(ctx, convID)
	}
}

// CreateConversation 在当前激活或指定归属学习空间下创建新对话会话。
func (s *Service) CreateConversation(
	ctx context.Context,
	actorPublicID string,
	in CreateConvInput,
) (Conversation, error) {
	sp, err := s.spaces.LoadSpace(ctx, actorPublicID, strings.TrimSpace(in.SpacePublicID))
	if err != nil {
		return Conversation{}, err
	}
	title := strings.TrimSpace(in.Title)
	if title == "" {
		title = DefaultConvTitle
	}
	if utf8.RuneCountInString(title) > MaxTitleRunes {
		return Conversation{}, apperr.Invalid("会话标题不能超过 255 个字符")
	}
	now := s.clock.Now().UTC()
	conv := Conversation{
		ID:              cognorautil.NewPrefixedID("conv"),
		UserID:          sp.UserID,
		SpaceID:         sp.SpaceID,
		SpacePublicID:   sp.SpacePublicID,
		Title:           title,
		LifecycleStatus: LifecycleActive,
		State:           "IDLE",
		CreatedAt:       now,
		UpdatedAt:       now,
	}
	if err := s.repo.CreateConv(ctx, conv); err != nil {
		return Conversation{}, err
	}
	return conv, nil
}

// ListConversations 按最近消息时间倒序游标分页返回用户当前空间下的活跃会话。
func (s *Service) ListConversations(
	ctx context.Context,
	actorPublicID string,
	filter ListConvFilter,
) (cognorautil.CursorPage[Conversation], error) {
	sp, err := s.spaces.LoadSpace(ctx, actorPublicID, strings.TrimSpace(filter.SpacePublicID))
	if err != nil {
		return cognorautil.CursorPage[Conversation]{}, err
	}
	cur, err := decodeCursor(filter.Cursor)
	if err != nil {
		return cognorautil.CursorPage[Conversation]{}, err
	}
	limit := normalizeLimit(filter.Limit)
	rows, err := s.repo.ListConvs(ctx, sp.UserID, sp.SpaceID, cur, limit+1)
	if err != nil {
		return cognorautil.CursorPage[Conversation]{}, err
	}
	hasNext := len(rows) > limit
	if hasNext {
		rows = rows[:limit]
	}
	for i := range rows {
		rows[i].SpacePublicID = sp.SpacePublicID
		rows[i].State = s.deriveConvState(ctx, sp.UserID, rows[i])
	}
	var nextCur *string
	if hasNext && len(rows) > 0 {
		last := rows[len(rows)-1]
		anchorAt := last.CreatedAt
		if last.LastMessageAt != nil {
			anchorAt = *last.LastMessageAt
		}
		tok := encodeCursor(anchorAt, last.ID)
		nextCur = &tok
	}
	return cognorautil.CursorPage[Conversation]{
		Items:      rows,
		HasNext:    hasNext,
		NextCursor: nextCur,
	}, nil
}

// GetConversation 读取会话详情、派生状态以及当前未处理的待审批或待输入提示。
func (s *Service) GetConversation(
	ctx context.Context,
	actorPublicID, convID string,
) (ConversationDetail, error) {
	sp, err := s.spaces.LoadSpace(ctx, actorPublicID, "")
	if err != nil {
		return ConversationDetail{}, err
	}
	conv, err := s.repo.GetConv(ctx, sp.UserID, sp.SpaceID, strings.TrimSpace(convID))
	if errors.Is(err, apperr.ErrNotFound) {
		return ConversationDetail{}, ErrConvNotFound
	}
	if err != nil {
		return ConversationDetail{}, err
	}
	conv.SpacePublicID = sp.SpacePublicID
	detail := ConversationDetail{Conversation: conv}
	detail.State = "IDLE"

	runRef := conv.ActiveRunID
	if runRef == nil {
		runRef = conv.LastRunID
	}
	if runRef == nil || *runRef == "" {
		return detail, nil
	}
	run, rErr := s.repo.GetRun(ctx, sp.UserID, *runRef)
	if rErr != nil {
		return detail, nil
	}
	detail.State = string(run.Status)
	s.populateWaitingInfo(ctx, &detail, run)
	return detail, nil
}

func (s *Service) populateWaitingInfo(ctx context.Context, detail *ConversationDetail, run Run) {
	if run.Status == RunWaitingInput {
		detail.PendingInputPrompt = extractInputPrompt(run.CheckpointJSON)
		detail.PendingInputExpiresAt = run.WaitingDeadline
		return
	}
	if run.Status != RunWaitingApproval {
		return
	}
	pa, err := s.repo.GetLatestPending(ctx, run.ID)
	if err != nil || pa.Status != PendingWait {
		return
	}
	detail.PendingApproval = &PendingView{
		RunID:      pa.RunID,
		SequenceNo: pa.SequenceNo,
		ToolName:   pa.ToolName,
		Prompt:     approvalPromptFor(pa.ToolName),
		Preview:    pa.PreviewJSON,
		ExpiresAt:  pa.ExpiresAt,
		Actions:    []string{string(ActionApprove), string(ActionReject)},
	}
}

func (s *Service) deriveConvState(ctx context.Context, userID uint64, conv Conversation) string {
	ref := conv.ActiveRunID
	if ref == nil {
		ref = conv.LastRunID
	}
	if ref == nil || *ref == "" {
		return "IDLE"
	}
	run, err := s.repo.GetRun(ctx, userID, *ref)
	if err != nil {
		return "IDLE"
	}
	return string(run.Status)
}

// RenameConversation 修改当前空间下会话的标题并失效对话上下文缓存。
func (s *Service) RenameConversation(
	ctx context.Context,
	actorPublicID, convID, rawTitle string,
) (Conversation, error) {
	title := strings.TrimSpace(rawTitle)
	if title == "" || utf8.RuneCountInString(title) > MaxTitleRunes {
		return Conversation{}, apperr.Invalid("会话标题须在 1 到 255 个字符之间")
	}
	sp, err := s.spaces.LoadSpace(ctx, actorPublicID, "")
	if err != nil {
		return Conversation{}, err
	}
	cid := strings.TrimSpace(convID)
	if err := s.repo.RenameConv(ctx, sp.UserID, sp.SpaceID, cid, title, s.clock.Now().UTC()); err != nil {
		if errors.Is(err, apperr.ErrNotFound) {
			return Conversation{}, ErrConvNotFound
		}
		return Conversation{}, err
	}
	s.invalidateConvCtx(ctx, cid)
	conv, err := s.repo.GetConv(ctx, sp.UserID, sp.SpaceID, cid)
	if err != nil {
		return Conversation{}, err
	}
	conv.SpacePublicID = sp.SpacePublicID
	conv.State = s.deriveConvState(ctx, sp.UserID, conv)
	return conv, nil
}

// DeleteConversation 在单事务内硬删除会话及全部 7 张关联表记录，并主动失效 Redis conv_ctx。
func (s *Service) DeleteConversation(ctx context.Context, actorPublicID, convID string) error {
	sp, err := s.spaces.LoadSpace(ctx, actorPublicID, "")
	if err != nil {
		return err
	}
	cid := strings.TrimSpace(convID)
	oldRuns, err := s.stopBeforeDelete(ctx, sp, cid)
	if err != nil {
		return err
	}
	err = s.runTx(ctx, func(txCtx context.Context) error {
		conv, lockErr := s.repo.LockConvForUpdate(txCtx, sp.UserID, sp.SpaceID, cid)
		if errors.Is(lockErr, apperr.ErrNotFound) {
			return ErrConvNotFound
		}
		if lockErr != nil {
			return lockErr
		}
		if conv.ActiveRunID != nil {
			oldRuns = append(oldRuns, *conv.ActiveRunID)
			s.runs.Cancel(*conv.ActiveRunID, sp.UserID, sp.SpaceID)
		}
		if conv.LastRunID != nil {
			oldRuns = append(oldRuns, *conv.LastRunID)
		}
		return s.repo.HardDeleteConv(txCtx, sp.UserID, sp.SpaceID, cid)
	})
	if err != nil {
		return err
	}
	for _, rid := range oldRuns {
		s.runs.Evict(rid)
	}
	s.invalidateConvCtx(ctx, cid)
	return nil
}

func (s *Service) stopBeforeDelete(ctx context.Context, sp SpaceInfo, cid string) ([]string, error) {
	pre, err := s.repo.GetConv(ctx, sp.UserID, sp.SpaceID, cid)
	if err != nil {
		return nil, nil
	}
	var ids []string
	if pre.LastRunID != nil {
		ids = append(ids, *pre.LastRunID)
	}
	if pre.ActiveRunID == nil {
		return ids, nil
	}
	ids = append(ids, *pre.ActiveRunID)
	doneCh, active := s.runs.Cancel(*pre.ActiveRunID, sp.UserID, sp.SpaceID)
	if !active {
		return ids, nil
	}
	select {
	case <-doneCh:
		return ids, nil
	case <-ctx.Done():
		return nil, ctx.Err()
	}
}

// Shutdown 响应 SIGTERM：取消全部活跃后台 Run，等待优雅落库，并兜底将残留 RUNNING 置为 INTERRUPTED。
func (s *Service) Shutdown(ctx context.Context) error {
	runErr := s.runs.Shutdown(ctx)
	dbCtx, cancel := context.WithTimeout(context.Background(), s.cfg.DBCommitTimeout)
	defer cancel()
	dbErr := s.runTx(dbCtx, func(txCtx context.Context) error {
		_, err := s.repo.MarkRunningInterrupted(txCtx, s.clock.Now().UTC())
		return err
	})
	if runErr != nil {
		return runErr
	}
	return dbErr
}
