package assistant

import (
	"context"
	"strings"
	"sync"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

const (
	eventStart         = "start"
	eventStage         = "stage"
	eventToolCall      = "tool_call"
	eventToolResult    = "tool_result"
	eventDelta         = "delta"
	eventInputRequired = "input_required"
	eventFinal         = "final"
	eventDone          = "done"
	eventError         = "error"
	eventCancelled     = "cancelled"
)

// RunStream 为单个后台 Run 维护单调递增 seq、256 KB 淘汰缓冲与多订阅者非阻塞广播。
type RunStream struct {
	runID     string
	requestID string
	maxBytes  int
	clock     cognorautil.Clock

	mu         sync.Mutex
	events     []StreamEvent
	sizes      []int
	bufBytes   int
	minSeq     int64
	nextSeq    int64
	evicted    bool
	closed     bool
	finishedAt time.Time
	nextSubID  uint64
	subs       map[uint64]chan struct{}
}

// NewRunStream 构造绑定单次 Run 的共享事件流缓冲。
func NewRunStream(runID, requestID string, maxBytes int, clock cognorautil.Clock) *RunStream {
	if maxBytes <= 0 {
		maxBytes = 256 * 1024
	}
	if clock == nil {
		clock = cognorautil.RealClock{}
	}
	return &RunStream{
		runID:     runID,
		requestID: requestID,
		maxBytes:  maxBytes,
		clock:     clock,
		subs:      make(map[uint64]chan struct{}),
	}
}

// Publish 分配递增 seq 写入事件缓冲，超出 256 KB 上限时淘汰最早的非终态事件并唤醒订阅者。
func (s *RunStream) Publish(ev StreamEvent) int64 {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.closed {
		return s.nextSeq
	}
	s.nextSeq++
	ev.Seq = s.nextSeq
	if ev.RunID == "" {
		ev.RunID = s.runID
	}
	if ev.RequestID == "" {
		ev.RequestID = s.requestID
	}
	if ev.Timestamp == "" {
		ev.Timestamp = s.clock.Now().UTC().Format(time.RFC3339)
	}
	sz := estimateEventBytes(ev)
	s.events = append(s.events, ev)
	s.sizes = append(s.sizes, sz)
	s.bufBytes += sz
	if s.minSeq == 0 {
		s.minSeq = ev.Seq
	}
	s.evictLocked()
	s.notifyLocked()
	return ev.Seq
}

// Close 标记事件流已终结并唤醒所有等待订阅者，后续 Publish 将被忽略。
func (s *RunStream) Close() {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.closed {
		return
	}
	s.closed = true
	s.finishedAt = s.clock.Now().UTC()
	s.notifyLocked()
}

// Stats 返回当前缓冲字节数、最小保留序号及淘汰标记（供监控与测试断言）。
func (s *RunStream) Stats() (bufBytes int, minSeq, lastSeq int64, evicted, closed bool) {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.bufBytes, s.minSeq, s.nextSeq, s.evicted, s.closed
}

// Subscribe 从 afterSeq 之后顺序消费事件；若发生 256 KB 缓冲淘汰则发 stage(resyncing) 并等待完整终态。
func (s *RunStream) Subscribe(
	ctx context.Context,
	afterSeq int64,
	onEvent func(StreamEvent) error,
) error {
	if onEvent == nil {
		return nil
	}
	subID, ch, resyncing := s.addSubscriber(afterSeq)
	defer s.removeSubscriber(subID)

	cursor := afterSeq
	if resyncing {
		if err := onEvent(StreamEvent{
			Event:     eventStage,
			RequestID: s.requestID,
			RunID:     s.runID,
			Seq:       0,
			Timestamp: s.clock.Now().UTC().Format(time.RFC3339),
			Stage:     "resyncing",
		}); err != nil {
			return err
		}
		cursor = 0
	}

	for {
		batch, closed, nextCursor := s.readAfter(cursor, resyncing)
		cursor = nextCursor
		for _, ev := range batch {
			if err := onEvent(ev); err != nil {
				return err
			}
		}
		if closed {
			return nil
		}
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-ch:
		}
	}
}

func (s *RunStream) addSubscriber(afterSeq int64) (uint64, chan struct{}, bool) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.nextSubID++
	id := s.nextSubID
	ch := make(chan struct{}, 1)
	s.subs[id] = ch
	resyncing := s.evicted && afterSeq < s.minSeq
	return id, ch, resyncing
}

func (s *RunStream) removeSubscriber(id uint64) {
	s.mu.Lock()
	defer s.mu.Unlock()
	delete(s.subs, id)
}

func (s *RunStream) readAfter(cursor int64, resyncing bool) ([]StreamEvent, bool, int64) {
	s.mu.Lock()
	defer s.mu.Unlock()
	nextCursor := cursor
	var out []StreamEvent
	for _, ev := range s.events {
		if ev.Seq <= cursor {
			continue
		}
		nextCursor = ev.Seq
		if resyncing && !isCompletionEvent(ev.Event) {
			continue
		}
		out = append(out, ev)
	}
	return out, s.closed, nextCursor
}

func (s *RunStream) evictLocked() {
	// 始终保留终态交付事件（final/done/input_required/error/cancelled），确保 resyncing 可拿全量结果。
	for s.bufBytes > s.maxBytes && len(s.events) > 1 {
		if isCompletionEvent(s.events[0].Event) {
			break
		}
		s.bufBytes -= s.sizes[0]
		s.events = s.events[1:]
		s.sizes = s.sizes[1:]
		s.evicted = true
	}
	if len(s.events) > 0 {
		s.minSeq = s.events[0].Seq
	}
}

func (s *RunStream) notifyLocked() {
	for _, ch := range s.subs {
		select {
		case ch <- struct{}{}:
		default:
		}
	}
}

func isCompletionEvent(kind string) bool {
	return kind == eventFinal || kind == eventDone ||
		kind == eventInputRequired || kind == eventError || kind == eventCancelled
}

func estimateEventBytes(ev StreamEvent) int {
	// 估算单帧序列化后的内存与 JSON 体量，保证 256 KB 缓冲硬上限可控。
	return 96 + len(ev.Event) + len(ev.RequestID) + len(ev.RunID) +
		len(ev.Stage) + len(ev.Field) + len(ev.Delta) +
		len(ev.ErrorCode) + len(ev.Message) + len(ev.Result) + len(ev.Timestamp)
}

// deltaCoalescer 在 40ms 时间窗内使用 strings.Builder 合并同字段文本增量，遇到非增量事件立即刷出。
type deltaCoalescer struct {
	stream   *RunStream
	interval time.Duration
	tg       *cognorautil.TaskGroup

	mu     sync.Mutex
	field  string
	buf    strings.Builder
	stopCh chan struct{}
	once   sync.Once
}

func newDeltaCoalescer(stream *RunStream, interval time.Duration, tg *cognorautil.TaskGroup) *deltaCoalescer {
	c := &deltaCoalescer{
		stream:   stream,
		interval: interval,
		tg:       tg,
		stopCh:   make(chan struct{}),
	}
	if interval > 0 && tg != nil {
		tg.Go(context.Background(), "delta-coalescer-"+stream.runID, c.runTicker)
	}
	return c
}

func (c *deltaCoalescer) runTicker(_ context.Context) {
	ticker := time.NewTicker(c.interval)
	defer ticker.Stop()
	for {
		select {
		case <-c.stopCh:
			return
		case <-ticker.C:
			c.Flush()
		}
	}
}

func (c *deltaCoalescer) Add(field, delta string) {
	if delta == "" {
		return
	}
	if field == "" {
		field = "reply"
	}
	c.mu.Lock()
	if c.buf.Len() > 0 && c.field != field {
		c.flushLocked()
	}
	c.field = field
	c.buf.WriteString(delta)
	c.mu.Unlock()
}

func (c *deltaCoalescer) Flush() {
	c.mu.Lock()
	c.flushLocked()
	c.mu.Unlock()
}

func (c *deltaCoalescer) Stop() {
	c.once.Do(func() { close(c.stopCh) })
	if c.tg != nil {
		c.tg.Wait()
	}
	c.Flush()
}

func (c *deltaCoalescer) flushLocked() {
	if c.buf.Len() == 0 {
		return
	}
	text := c.buf.String()
	field := c.field
	c.buf.Reset()
	c.stream.Publish(StreamEvent{
		Event: eventDelta,
		Field: field,
		Delta: text,
	})
}
