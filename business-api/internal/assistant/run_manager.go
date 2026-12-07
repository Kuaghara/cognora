package assistant

import (
	"context"
	"log/slog"
	"sync"
	"sync/atomic"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

type runMeta struct {
	RunID     string
	ConvID    string
	RequestID string
	UserID    uint64
	SpaceID   uint64
}

type managedRun struct {
	meta           runMeta
	stream         *RunStream
	cancel         context.CancelFunc
	doneCh         chan struct{}
	explicitCancel atomic.Bool
	shutdownCancel atomic.Bool
}

type retainedRun struct {
	meta       runMeta
	stream     *RunStream
	finishedAt time.Time
}

type runExecFunc func(
	runCtx context.Context,
	stream *RunStream,
	isExplicitCancel func() bool,
	isShutdownCancel func() bool,
)

// RunManager 统一托管所有解耦后台 Run 的并发硬上限（50）、60s 保留缓冲（50）与停服优雅收尾。
type RunManager struct {
	cfg    StreamCfg
	clock  cognorautil.Clock
	tg     *cognorautil.TaskGroup
	logger *slog.Logger

	mu           sync.Mutex
	shuttingDown bool
	active       map[string]*managedRun
	retained     map[string]*retainedRun
}

// NewRunManager 构造后台 Run 调度与内存保留管理器。
func NewRunManager(cfg StreamCfg, clock cognorautil.Clock, logger *slog.Logger) *RunManager {
	cfg = cfg.WithDefaults()
	if clock == nil {
		clock = cognorautil.RealClock{}
	}
	if logger == nil {
		logger = slog.Default()
	}
	return &RunManager{
		cfg:      cfg,
		clock:    clock,
		tg:       cognorautil.NewTaskGroup(logger),
		logger:   logger,
		active:   make(map[string]*managedRun),
		retained: make(map[string]*retainedRun),
	}
}

// Start 为指定 Run 分配独立超时后台上下文并启动执行协程，客户端断连不中断后台 Run。
func (m *RunManager) Start(parentCtx context.Context, meta runMeta, execFn runExecFunc) (*RunStream, error) {
	m.mu.Lock()
	m.sweepRetainedLocked()
	if m.shuttingDown {
		m.mu.Unlock()
		return nil, apperr.UpstreamDown("服务正在停机，暂不接收新对话任务", nil)
	}
	if len(m.active) >= m.cfg.MaxConcurrentRuns {
		m.mu.Unlock()
		return nil, ErrRunBusy
	}
	if existing, ok := m.active[meta.RunID]; ok {
		m.mu.Unlock()
		return existing.stream, nil
	}

	stream := NewRunStream(meta.RunID, meta.RequestID, m.cfg.MaxBufferBytes, m.clock)
	runCtx, cancel := cognorautil.DetachContext(parentCtx, m.cfg.RunMaxDuration)
	mr := &managedRun{
		meta:   meta,
		stream: stream,
		cancel: cancel,
		doneCh: make(chan struct{}),
	}
	m.active[meta.RunID] = mr
	delete(m.retained, meta.RunID)
	m.mu.Unlock()

	m.tg.Go(runCtx, "assistant-run-"+meta.RunID, func(ctx context.Context) {
		defer cancel()
		defer close(mr.doneCh)
		defer func() {
			// 先迁移至 retained 再关闭 stream，确保订阅者退出时活跃计数与 60s 保留态已完全一致。
			m.finishRun(mr)
			stream.Close()
		}()
		execFn(ctx, stream, mr.explicitCancel.Load, mr.shutdownCancel.Load)
	})
	return stream, nil
}

// Lookup 查找仍活跃或处于 60s 内存保留期内的 RunStream，严格校验用户与空间归属。
func (m *RunManager) Lookup(runID string, userID, spaceID uint64) (*RunStream, bool) {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.sweepRetainedLocked()
	if mr, ok := m.active[runID]; ok {
		if mr.meta.UserID == userID && mr.meta.SpaceID == spaceID {
			return mr.stream, true
		}
		return nil, false
	}
	if rr, ok := m.retained[runID]; ok {
		if rr.meta.UserID == userID && rr.meta.SpaceID == spaceID {
			return rr.stream, true
		}
		return nil, false
	}
	return nil, false
}

// Cancel 显式中止运行中的后台 Run，并返回完成信号通道供调用方等待终态落库。
func (m *RunManager) Cancel(runID string, userID, spaceID uint64) (<-chan struct{}, bool) {
	m.mu.Lock()
	mr, ok := m.active[runID]
	if !ok || mr.meta.UserID != userID || mr.meta.SpaceID != spaceID {
		m.mu.Unlock()
		return nil, false
	}
	mr.explicitCancel.Store(true)
	cancel := mr.cancel
	done := mr.doneCh
	m.mu.Unlock()
	cancel()
	return done, true
}

// Evict 主动从 60s 保留缓冲中移除指定 RunStream，避免挂起态被取消/过期后回放陈旧事件。
func (m *RunManager) Evict(runID string) {
	if runID == "" {
		return
	}
	m.mu.Lock()
	delete(m.retained, runID)
	m.mu.Unlock()
}

// ActiveCount 返回当前运行中的后台 Run 数量。
func (m *RunManager) ActiveCount() int {
	m.mu.Lock()
	defer m.mu.Unlock()
	return len(m.active)
}

// RetainedCount 返回当前仍在 60s 内存保留期内的已完成 RunStream 数量。
func (m *RunManager) RetainedCount() int {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.sweepRetainedLocked()
	return len(m.retained)
}

// Shutdown 停服时标记停机态、取消全部活跃 Run 并等待后台协程完成 INTERRUPTED 落库。
func (m *RunManager) Shutdown(ctx context.Context) error {
	m.mu.Lock()
	m.shuttingDown = true
	cancels := make([]context.CancelFunc, 0, len(m.active))
	for _, mr := range m.active {
		mr.shutdownCancel.Store(true)
		cancels = append(cancels, mr.cancel)
	}
	m.mu.Unlock()

	for _, cancel := range cancels {
		cancel()
	}

	waitDone := make(chan struct{})
	waitTG := cognorautil.NewTaskGroup(m.logger)
	waitTG.Go(context.Background(), "run-manager-wait", func(_ context.Context) {
		m.tg.Wait()
		close(waitDone)
	})
	select {
	case <-waitDone:
		waitTG.Wait()
		return nil
	case <-ctx.Done():
		return ctx.Err()
	}
}

func (m *RunManager) finishRun(mr *managedRun) {
	m.mu.Lock()
	defer m.mu.Unlock()
	delete(m.active, mr.meta.RunID)
	m.sweepRetainedLocked()
	m.retained[mr.meta.RunID] = &retainedRun{
		meta:       mr.meta,
		stream:     mr.stream,
		finishedAt: m.clock.Now().UTC(),
	}
	for len(m.retained) > m.cfg.RetainedRunsMax {
		m.evictOldestRetainedLocked()
	}
}

func (m *RunManager) sweepRetainedLocked() {
	now := m.clock.Now().UTC()
	for id, rr := range m.retained {
		if now.Sub(rr.finishedAt) >= m.cfg.RetainedTTL {
			delete(m.retained, id)
		}
	}
}

func (m *RunManager) evictOldestRetainedLocked() {
	var (
		oldestID string
		oldestAt time.Time
	)
	for id, rr := range m.retained {
		if oldestID == "" || rr.finishedAt.Before(oldestAt) {
			oldestID = id
			oldestAt = rr.finishedAt
		}
	}
	if oldestID != "" {
		delete(m.retained, oldestID)
	}
}
