package httptransport

import (
	"context"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/go-chi/chi/v5"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/assistant"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

// mountAssistantRoutes 注册 docs/03 §3.4 全部 AI 助学团会话、记忆、连接解耦流与取消路由。
func (e *routeEnv) mountAssistantRoutes(r chi.Router) {
	if e.deps.Assistant == nil {
		return
	}
	r.Route("/assistant", func(ar chi.Router) {
		ar.Group(func(rest chi.Router) {
			rest.Use(e.authMW, e.genRL, e.timeoutMW, e.jsonCapMW)
			rest.Get("/conversations", e.api.Handle(e.handleListConvs))
			rest.With(e.dedupMW).Post("/conversations", e.api.Handle(e.handleCreateConv))
			rest.Get("/conversations/{id}", e.api.Handle(e.handleGetConv))
			rest.Patch("/conversations/{id}", e.api.Handle(e.handleRenameConv))
			rest.Delete("/conversations/{id}", e.api.Handle(e.handleDeleteConv))
			rest.Get("/conversations/{id}/messages", e.api.Handle(e.handleListMsgs))
			rest.Post("/runs/{runId}/cancel", e.api.Handle(e.handleCancelRun))
			rest.Get("/memory", e.api.Handle(e.handleListMemory))
			rest.With(e.dedupMW).Put("/memory", e.api.Handle(e.handleSaveMemory))
		})
		// 流式端点不挂载 REST 短超时中间件，客户端断连仅退订，不取消后台 Run。
		ar.Group(func(sr chi.Router) {
			sr.Use(e.authMW, e.genRL, e.jsonCapMW)
			sr.With(e.aiMinRL, e.aiDayRL).Post("/conversations/{id}/messages/stream", e.api.Handle(e.handleSendMsgStream))
			sr.With(e.aiMinRL, e.aiDayRL).Post("/conversations/{id}/runs/{runId}/approval", e.api.Handle(e.handleApprovalStream))
			sr.With(e.aiMinRL, e.aiDayRL).Post("/runs/{runId}/resume/stream", e.api.Handle(e.handleResumeStream))
			sr.With(e.aiMinRL, e.aiDayRL).Post(
				"/runs/{runId}/approvals/{sequenceNo}/stream", e.api.Handle(e.handleSeqApprovalStream),
			)
			sr.Get("/runs/{runId}/stream", e.api.Handle(e.handleSubscribeRun))
		})
	})
}

func (e *routeEnv) handleListConvs(c *Context) error {
	page, err := e.deps.Assistant.ListConversations(c.Ctx(), c.UserID(), assistant.ListConvFilter{
		SpacePublicID: c.Query("spaceId"),
		Cursor:        c.Query("cursor"),
		Limit:         parseQueryInt(c, "limit", assistant.DefaultPageLimit),
	})
	if err != nil {
		return err
	}
	items := make([]convDTO, 0, len(page.Items))
	for _, it := range page.Items {
		items = append(items, toConvDTO(it))
	}
	return c.OK(convPageDTO{
		Items:      items,
		NextCursor: derefStr(page.NextCursor),
		HasNext:    page.HasNext,
	})
}

func (e *routeEnv) handleCreateConv(c *Context) error {
	var req createConvReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	conv, err := e.deps.Assistant.CreateConversation(c.Ctx(), c.UserID(), assistant.CreateConvInput{
		SpacePublicID: req.SpaceID,
		Title:         req.Title,
	})
	if err != nil {
		return err
	}
	return c.OK(toConvDTO(conv))
}

func (e *routeEnv) handleGetConv(c *Context) error {
	detail, err := e.deps.Assistant.GetConversation(c.Ctx(), c.UserID(), c.Param("id"))
	if err != nil {
		return err
	}
	return c.OK(toConvDetailDTO(detail))
}

func (e *routeEnv) handleRenameConv(c *Context) error {
	var req renameConvReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	conv, err := e.deps.Assistant.RenameConversation(c.Ctx(), c.UserID(), c.Param("id"), req.Title)
	if err != nil {
		return err
	}
	return c.OK(toConvDTO(conv))
}

func (e *routeEnv) handleDeleteConv(c *Context) error {
	convID := c.Param("id")
	if err := e.deps.Assistant.DeleteConversation(c.Ctx(), c.UserID(), convID); err != nil {
		return err
	}
	return c.OK(map[string]any{"deleted": true, "id": convID})
}

func (e *routeEnv) handleListMsgs(c *Context) error {
	page, err := e.deps.Assistant.ListMessages(c.Ctx(), c.UserID(), c.Param("id"), assistant.ListMsgFilter{
		Before: c.Query("before"),
		Limit:  parseQueryInt(c, "limit", assistant.DefaultPageLimit),
	})
	if err != nil {
		return err
	}
	items := make([]msgDTO, 0, len(page.Items))
	for _, it := range page.Items {
		items = append(items, toMsgDTO(it))
	}
	return c.OK(msgPageDTO{
		Items:      items,
		NextCursor: derefStr(page.NextCursor),
		HasNext:    page.HasNext,
	})
}

func (e *routeEnv) handleCancelRun(c *Context) error {
	run, err := e.deps.Assistant.CancelRun(c.Ctx(), c.UserID(), c.Param("runId"))
	if err != nil {
		return err
	}
	finished := ""
	if run.FinishedAt != nil {
		finished = fmtTime(*run.FinishedAt)
	}
	return c.OK(cancelRunDTO{
		RunID:          run.ID,
		ConversationID: run.ConversationID,
		Status:         string(run.Status),
		FinishedAt:     finished,
	})
}

func (e *routeEnv) handleListMemory(c *Context) error {
	items, err := e.deps.Assistant.ListMemory(
		c.Ctx(), c.UserID(), c.Query("memoryType"), parseQueryInt(c, "limit", assistant.DefaultPageLimit),
	)
	if err != nil {
		return err
	}
	out := make([]memoryDTO, 0, len(items))
	for _, it := range items {
		out = append(out, toMemoryDTO(it))
	}
	return c.OK(map[string]any{"items": out})
}

func (e *routeEnv) handleSaveMemory(c *Context) error {
	var req saveMemoryReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	saved, err := e.deps.Assistant.SaveMemory(c.Ctx(), c.UserID(), assistant.SaveMemoryInput{
		ID:                   req.ID,
		SourceConversationID: req.SourceConversationID,
		MemoryType:           req.MemoryType,
		ContentJSON:          req.Content,
	})
	if err != nil {
		return err
	}
	return c.OK(toMemoryDTO(saved))
}

func (e *routeEnv) handleSendMsgStream(c *Context) error {
	var req sendMsgReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	handle, err := e.deps.Assistant.SendMessage(c.Ctx(), c.UserID(), c.Param("id"), assistant.SendMsgInput{
		Content:              req.Content,
		ClientMessageID:      req.ClientMessageID,
		RequestID:            c.RequestID(),
		ExpectedStateVersion: req.ExpectedStateVersion,
	})
	if err != nil {
		return err
	}
	return e.pipeRunStream(c, handle)
}

func (e *routeEnv) handleResumeStream(c *Context) error {
	var req resumeRunReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	convID := strings.TrimSpace(req.ConversationID)
	if convID == "" {
		return apperr.Invalid("conversationId 不能为空")
	}
	handle, err := e.deps.Assistant.ResumeInput(c.Ctx(), c.UserID(), convID, c.Param("runId"), assistant.ResumeInputReq{
		Content:              req.Content,
		ClientMessageID:      req.ClientMessageID,
		RequestID:            c.RequestID(),
		ExpectedStateVersion: req.ExpectedStateVersion,
	})
	if err != nil {
		return err
	}
	return e.pipeRunStream(c, handle)
}

func (e *routeEnv) handleApprovalStream(c *Context) error {
	var req approvalReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	handle, err := e.deps.Assistant.ResolveApproval(
		c.Ctx(), c.UserID(), c.Param("id"), c.Param("runId"),
		assistant.ApproveInput{
			Decision:   assistant.ApprovalAction(strings.ToUpper(strings.TrimSpace(req.Decision))),
			SequenceNo: req.SequenceNo,
			Content:    req.Content,
			RequestID:  c.RequestID(),
		},
	)
	if err != nil {
		return err
	}
	return e.pipeRunStream(c, handle)
}

func (e *routeEnv) handleSeqApprovalStream(c *Context) error {
	var req approvalReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	seqNum, err := strconv.ParseUint(strings.TrimSpace(c.Param("sequenceNo")), 10, 32)
	if err != nil || seqNum == 0 {
		return apperr.Invalid("sequenceNo 必须为正整数")
	}
	convID := strings.TrimSpace(req.ConversationID)
	if convID == "" {
		return apperr.Invalid("conversationId 不能为空")
	}
	handle, err := e.deps.Assistant.ResolveApproval(
		c.Ctx(), c.UserID(), convID, c.Param("runId"),
		assistant.ApproveInput{
			Decision:   assistant.ApprovalAction(strings.ToUpper(strings.TrimSpace(req.Decision))),
			SequenceNo: uint32(seqNum),
			Content:    req.Content,
			RequestID:  c.RequestID(),
		},
	)
	if err != nil {
		return err
	}
	return e.pipeRunStream(c, handle)
}

func (e *routeEnv) handleSubscribeRun(c *Context) error {
	afterSeq, err := parseAfterSeq(c)
	if err != nil {
		return err
	}
	handle, err := e.deps.Assistant.Subscribe(c.Ctx(), c.UserID(), c.Param("runId"), afterSeq)
	if err != nil {
		return err
	}
	return e.pipeRunStream(c, handle)
}

func parseAfterSeq(c *Context) (int64, error) {
	raw := strings.TrimSpace(c.Query("after_seq"))
	if raw == "" {
		raw = strings.TrimSpace(c.Header("Last-Event-ID"))
	}
	if raw == "" {
		return 0, nil
	}
	val, err := strconv.ParseInt(raw, 10, 64)
	if err != nil || val < 0 {
		return 0, apperr.Invalid("after_seq 必须为非负整数")
	}
	return val, nil
}

type runSSEPipe struct {
	mu      sync.Mutex
	writer  *SSEWriter
	lastSeq int64
	cancel  context.CancelFunc
	tg      *cognorautil.TaskGroup
}

// pipeRunStream 按 RunStream 原始单调 seq 输出 SSE 帧并挂载 15s 心跳，断连只退订不取消后台 Run。
func (e *routeEnv) pipeRunStream(c *Context, handle *assistant.StreamHandle) error {
	hb := e.deps.SSEHeartbeatInterval
	if hb <= 0 {
		hb = defaultSSEHeartbeat
	}
	hbCtx, cancel := context.WithCancel(c.Ctx())
	pipe := &runSSEPipe{
		writer: NewSSEWriter(c.Writer(), handle.RequestID, e.deps.SSEWriteTimeout),
		cancel: cancel,
		tg:     cognorautil.NewTaskGroup(e.logger),
	}
	defer func() {
		cancel()
		pipe.tg.Wait()
	}()

	pipe.tg.Go(hbCtx, "assistant-sse-heartbeat", func(hCtx context.Context) {
		ticker := time.NewTicker(hb)
		defer ticker.Stop()
		for {
			select {
			case <-hCtx.Done():
				return
			case <-ticker.C:
				if err := pipe.sendHeartbeat(); err != nil {
					cancel()
					return
				}
			}
		}
	})

	_ = handle.Stream(hbCtx, func(ev assistant.StreamEvent) error {
		return pipe.sendEvent(ev)
	})
	return nil
}

func (p *runSSEPipe) sendEvent(ev assistant.StreamEvent) error {
	p.mu.Lock()
	defer p.mu.Unlock()
	if ev.Seq > p.lastSeq {
		p.lastSeq = ev.Seq
	}
	return p.writer.WriteEvent(ev.Seq, ev.Event, ev)
}

func (p *runSSEPipe) sendHeartbeat() error {
	p.mu.Lock()
	defer p.mu.Unlock()
	return p.writer.WriteHeartbeat(p.lastSeq)
}
