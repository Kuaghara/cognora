package assistant

import (
	"context"
	"encoding/json"
)

func (s *Service) buildDBReplayHandle(ctx context.Context, userID uint64, run Run) (*StreamHandle, error) {
	reqID := requestIDOf(run)
	ts := s.clock.Now().UTC().Format("2006-01-02T15:04:05Z")
	events := []StreamEvent{{
		Event:     eventStart,
		RequestID: reqID,
		RunID:     run.ID,
		Seq:       1,
		Timestamp: ts,
	}}
	switch run.Status {
	case RunCompleted:
		reply := ""
		msgID := ""
		if msg, err := s.repo.FindRunReply(ctx, userID, run.ID); err == nil {
			reply = msg.Content
			msgID = msg.ID
		}
		res, _ := marshalCanonical(map[string]any{
			"reply":          reply,
			"content":        reply,
			"messageId":      msgID,
			"conversationId": run.ConversationID,
			"runId":          run.ID,
			"model":          run.Model,
		})
		events = append(events,
			StreamEvent{Event: eventFinal, RequestID: reqID, RunID: run.ID, Seq: 2, Timestamp: ts, Result: res},
			StreamEvent{Event: eventDone, RequestID: reqID, RunID: run.ID, Seq: 3, Timestamp: ts},
		)
	case RunWaitingInput:
		res := buildInputPauseJSON(run.ID, extractInputPrompt(run.CheckpointJSON), "", run.WaitingDeadline)
		events = append(events, StreamEvent{
			Event: eventInputRequired, RequestID: reqID, RunID: run.ID, Seq: 2,
			Timestamp: ts, Field: string(WaitingInput), Result: res,
		})
	case RunWaitingApproval:
		var res json.RawMessage
		if pa, err := s.repo.GetLatestPending(ctx, run.ID); err == nil {
			res = buildApprovalPauseJSON(pa)
		}
		events = append(events, StreamEvent{
			Event: eventInputRequired, RequestID: reqID, RunID: run.ID, Seq: 2,
			Timestamp: ts, Field: string(WaitingApproval), Result: res,
		})
	case RunCancelled:
		events = append(events, StreamEvent{
			Event: eventCancelled, RequestID: reqID, RunID: run.ID, Seq: 2,
			Timestamp: ts, Message: "已停止生成",
		})
	default:
		code := run.ErrorCode
		if code == "" {
			code = "5000"
		}
		events = append(events, StreamEvent{
			Event: eventError, RequestID: reqID, RunID: run.ID, Seq: 2,
			Timestamp: ts, ErrorCode: code, Message: "对话任务未完成，请重试",
		})
	}
	return &StreamHandle{
		RunID:          run.ID,
		ConversationID: run.ConversationID,
		RequestID:      reqID,
		ReplayOnly:     true,
		consume: func(c context.Context, onEvent func(StreamEvent) error) error {
			for _, ev := range events {
				if err := c.Err(); err != nil {
					return err
				}
				if err := onEvent(ev); err != nil {
					return err
				}
			}
			return nil
		},
	}, nil
}
