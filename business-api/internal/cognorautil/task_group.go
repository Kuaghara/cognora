// Package cognorautil 提供零业务/存储依赖的纯基础工具与安全协程组。
package cognorautil

import (
	"context"
	"log/slog"
	"runtime/debug"
	"sync"
	"time"
)

// TaskGroup 统一托管后台协程生命周期并捕获 panic，避免业务包裸起 go func()。
type TaskGroup struct {
	wg     sync.WaitGroup
	logger *slog.Logger
}

// NewTaskGroup 创建绑定结构化日志的协程组；logger 为空时回退 slog.Default()。
func NewTaskGroup(logger *slog.Logger) *TaskGroup {
	if logger == nil {
		logger = slog.Default()
	}
	return &TaskGroup{logger: logger}
}

// Go 启动一个带 WaitGroup 跟踪与 panic 恢复的后台协程。
func (g *TaskGroup) Go(ctx context.Context, name string, fn func(context.Context)) {
	if fn == nil {
		return
	}
	g.wg.Add(1)
	go func() {
		defer g.wg.Done()
		defer func() {
			if rec := recover(); rec != nil {
				g.logger.Error(
					"background task panicked",
					slog.String("task", name),
					slog.Any("panic", rec),
					slog.String("stack", string(debug.Stack())),
				)
			}
		}()
		fn(ctx)
	}()
}

// Wait 阻塞直到组内全部已启动的后台协程退出。
func (g *TaskGroup) Wait() {
	g.wg.Wait()
}

// DetachContext 脱离上游请求取消信号但保留上下文值，用于后台续跑任务。
func DetachContext(parent context.Context, timeout time.Duration) (context.Context, context.CancelFunc) {
	if parent == nil {
		parent = context.Background()
	}
	base := context.WithoutCancel(parent)
	if timeout > 0 {
		return context.WithTimeout(base, timeout)
	}
	return context.WithCancel(base)
}
