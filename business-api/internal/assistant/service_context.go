package assistant

import (
	"context"
	"errors"
	"strings"
	"unicode/utf8"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/redis"
)

// ListMessages 按 (created_at DESC, id DESC) 游标分页读取会话历史消息。
func (s *Service) ListMessages(
	ctx context.Context,
	actorPublicID, convID string,
	filter ListMsgFilter,
) (cognorautil.CursorPage[Message], error) {
	sp, err := s.spaces.LoadSpace(ctx, actorPublicID, "")
	if err != nil {
		return cognorautil.CursorPage[Message]{}, err
	}
	cid := strings.TrimSpace(convID)
	if _, err := s.repo.GetConv(ctx, sp.UserID, sp.SpaceID, cid); err != nil {
		if errors.Is(err, apperr.ErrNotFound) {
			return cognorautil.CursorPage[Message]{}, ErrConvNotFound
		}
		return cognorautil.CursorPage[Message]{}, err
	}
	before, err := decodeCursor(filter.Before)
	if err != nil {
		return cognorautil.CursorPage[Message]{}, err
	}
	limit := normalizeLimit(filter.Limit)
	rows, err := s.repo.ListMessages(ctx, sp.UserID, cid, before, limit+1)
	if err != nil {
		return cognorautil.CursorPage[Message]{}, err
	}
	hasNext := len(rows) > limit
	if hasNext {
		rows = rows[:limit]
	}
	var nextCur *string
	if hasNext && len(rows) > 0 {
		last := rows[len(rows)-1]
		tok := encodeCursor(last.CreatedAt, last.ID)
		nextCur = &tok
	}
	return cognorautil.CursorPage[Message]{
		Items:      rows,
		HasNext:    hasNext,
		NextCursor: nextCur,
	}, nil
}

// ListMemory 读取当前学习空间下的结构化助教记忆。
func (s *Service) ListMemory(
	ctx context.Context,
	actorPublicID, memType string,
	limit int,
) ([]MemoryEntry, error) {
	sp, err := s.spaces.LoadSpace(ctx, actorPublicID, "")
	if err != nil {
		return nil, err
	}
	return s.repo.ListMemories(ctx, sp.UserID, sp.SpaceID, strings.TrimSpace(memType), normalizeLimit(limit))
}

// SaveMemory 写入或更新绑定当前用户与学习空间的结构化助教记忆。
func (s *Service) SaveMemory(
	ctx context.Context,
	actorPublicID string,
	in SaveMemoryInput,
) (MemoryEntry, error) {
	mType := strings.TrimSpace(in.MemoryType)
	if mType == "" || utf8.RuneCountInString(mType) > MaxMemTypeRunes {
		return MemoryEntry{}, apperr.Invalid("记忆类型须在 1 到 64 个字符之间")
	}
	canon, err := canonicalJSON(in.ContentJSON)
	if err != nil {
		return MemoryEntry{}, apperr.Invalid("记忆内容必须是合法 JSON")
	}
	sp, err := s.spaces.LoadSpace(ctx, actorPublicID, "")
	if err != nil {
		return MemoryEntry{}, err
	}
	if in.SourceConversationID != nil && strings.TrimSpace(*in.SourceConversationID) != "" {
		srcID := strings.TrimSpace(*in.SourceConversationID)
		if _, cErr := s.repo.GetConv(ctx, sp.UserID, sp.SpaceID, srcID); cErr != nil {
			if errors.Is(cErr, apperr.ErrNotFound) {
				return MemoryEntry{}, ErrConvNotFound
			}
			return MemoryEntry{}, cErr
		}
	}
	id := strings.TrimSpace(in.ID)
	if id == "" {
		id = cognorautil.NewPrefixedID("mem")
	} else if utf8.RuneCountInString(id) > MaxMemTypeRunes {
		return MemoryEntry{}, apperr.Invalid("记忆标识不能超过 64 个字符")
	}
	item := MemoryEntry{
		ID:                   id,
		UserID:               sp.UserID,
		SpaceID:              sp.SpaceID,
		SourceConversationID: in.SourceConversationID,
		MemoryType:           mType,
		ContentJSON:          canon,
		UpdatedAt:            s.clock.Now().UTC(),
	}
	err = s.runTx(ctx, func(txCtx context.Context) error {
		return s.repo.UpsertMemory(txCtx, item)
	})
	if err != nil {
		return MemoryEntry{}, err
	}
	return item, nil
}

// loadConvCtx 按 Cache-Aside 策略读取 45m Redis conv_ctx，并保持缓存与已提交用户消息一致。
func (s *Service) loadConvCtx(
	ctx context.Context,
	sp SpaceInfo,
	conv Conversation,
	excludeMsgID, newUserText string,
) (string, []ai.ChatMessage, error) {
	if summary, msgs, hit := s.loadCachedCtx(ctx, conv.ID, excludeMsgID, newUserText); hit {
		return summary, msgs, nil
	}
	recent, err := s.repo.ListRecentMsgs(ctx, sp.UserID, conv.ID, DefaultRecentMsgs+1)
	if err != nil {
		return "", nil, err
	}
	msgs := make([]ai.ChatMessage, 0, len(recent))
	cacheMsgs := make([]redis.ConvMsg, 0, len(recent))
	for _, m := range recent {
		cacheMsgs = append(cacheMsgs, redis.ConvMsg{Role: m.Role, Content: m.Content})
		if excludeMsgID != "" && m.ID == excludeMsgID {
			continue
		}
		msgs = append(msgs, ai.ChatMessage{Role: m.Role, Content: m.Content})
	}
	if len(msgs) > DefaultRecentMsgs {
		msgs = msgs[len(msgs)-DefaultRecentMsgs:]
	}
	if len(cacheMsgs) > DefaultRecentMsgs {
		cacheMsgs = cacheMsgs[len(cacheMsgs)-DefaultRecentMsgs:]
	}
	if s.cache != nil {
		_ = s.cache.SetConvCtx(ctx, conv.ID, redis.ConvCtx{
			ConversationID: conv.ID,
			Summary:        conv.SummaryText,
			AssistantName:  sp.AssistantName,
			AssistantBio:   sp.AssistantBio,
			RecentMessages: cacheMsgs,
		})
	}
	return conv.SummaryText, msgs, nil
}

func (s *Service) loadCachedCtx(
	ctx context.Context,
	convID, excludeMsgID, newUserText string,
) (string, []ai.ChatMessage, bool) {
	if s.cache == nil {
		return "", nil, false
	}
	cached, hit, err := s.cache.GetConvCtx(ctx, convID)
	if err != nil || !hit {
		return "", nil, false
	}
	msgs := make([]ai.ChatMessage, 0, len(cached.RecentMessages))
	for _, m := range cached.RecentMessages {
		msgs = append(msgs, ai.ChatMessage{Role: m.Role, Content: m.Content})
	}
	// 将本次已落库的新用户消息同步写入缓存，防止后续 RESUME_INPUT 丢失上一轮上下文。
	if excludeMsgID != "" && newUserText != "" {
		next := append(cached.RecentMessages, redis.ConvMsg{Role: "user", Content: newUserText})
		if len(next) > DefaultRecentMsgs {
			next = next[len(next)-DefaultRecentMsgs:]
		}
		cached.RecentMessages = next
		_ = s.cache.SetConvCtx(ctx, convID, cached)
	}
	return cached.Summary, msgs, true
}

func normalizeLimit(limit int) int {
	if limit <= 0 {
		return DefaultPageLimit
	}
	if limit > MaxPageLimit {
		return MaxPageLimit
	}
	return limit
}
