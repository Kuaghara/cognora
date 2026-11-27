package grpctransport

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"strings"
	"time"

	zhijianv1 "github.com/Kuaghara/complection/api/proto/gen/go/zhijian/v1"
	"github.com/Kuaghara/complection/business-api/internal/approval"
	"github.com/Kuaghara/complection/business-api/internal/idempotency"
	leaseauth "github.com/Kuaghara/complection/business-api/internal/lease"
	"github.com/Kuaghara/complection/business-api/internal/plan"
	"github.com/Kuaghara/complection/business-api/internal/recite"
	"github.com/Kuaghara/complection/business-api/internal/recommendation"
	"github.com/Kuaghara/complection/business-api/internal/report"
	"github.com/Kuaghara/complection/business-api/internal/security"
	"github.com/Kuaghara/complection/business-api/internal/space"
	"github.com/Kuaghara/complection/business-api/internal/wrongbook"
)

// ToolDependencies contains the business domains exposed to the AI Harness.
type ToolDependencies struct {
	Spaces          space.Service
	Plans           plan.Service
	Recite          recite.Service
	WrongBook       WrongBookToolService
	Reports         ReportToolService
	Recommendations RecommendationToolService
	Approvals       approval.Service
	Leases          leaseauth.Service
	Idempotency     idempotency.Service
}

// WrongBookToolService is the wrong-book subset exposed to the Harness.
type WrongBookToolService interface {
	List(ctx context.Context, actorUserID string, options wrongbook.ListOptions) (wrongbook.ListPage, error)
}

// ReportToolService is the report subset exposed to the Harness.
type ReportToolService interface {
	Weekly(ctx context.Context, actorUserID string) (report.WeeklyReport, error)
}

// RecommendationToolService is the recommendation write boundary.
type RecommendationToolService interface {
	Generate(
		ctx context.Context,
		actorUserID string,
		input recommendation.GenerateInput,
	) (recommendation.GenerateResult, error)
}

type planQueryArgs struct {
	Range    string   `json:"range"`
	Statuses []string `json:"statuses"`
	Limit    int      `json:"limit"`
}

type wrongBookQueryArgs struct {
	Sort         string `json:"sort"`
	KnowledgeTag string `json:"knowledgeTag"`
	Limit        int    `json:"limit"`
}

type reportQueryArgs struct {
	Range        string `json:"range"`
	KnowledgeTag string `json:"knowledgeTag"`
}

type planUpdateArgs struct {
	PlanPublicID string  `json:"planPublicId"`
	Title        *string `json:"title"`
	EndDate      *string `json:"endDate"`
	Status       *string `json:"status"`
}

type targetDateArgs struct {
	ExamDate        *string `json:"examDate"`
	ClearTargetDate bool    `json:"clearTargetDate"`
}

type reciteArticleArgs struct {
	Title   string `json:"title"`
	Content string `json:"content"`
}

type recommendationArgs struct {
	KnowledgeTags []string `json:"knowledgeTags"`
	Count         int      `json:"count"`
	Source        string   `json:"source"`
}

type planCreateArgs struct {
	Draft planDraftArgs `json:"draft"`
}

type planDraftArgs struct {
	Title         string          `json:"title"`
	StartDate     string          `json:"startDate"`
	EndDate       string          `json:"endDate"`
	Tasks         []planDraftTask `json:"tasks"`
	KnowledgeTags []string        `json:"knowledgeTags"`
}

type planDraftTask struct {
	Date            string `json:"date"`
	Title           string `json:"title"`
	DurationMinutes int    `json:"durationMinutes"`
	StartTime       string `json:"startTime,omitempty"`
	EndTime         string `json:"endTime,omitempty"`
}

const businessToolIdempotencyTTL = 24 * time.Hour

type businessToolReplaySnapshot struct {
	ResultJSON   string `json:"resultJson"`
	IsError      bool   `json:"isError"`
	ErrorCode    string `json:"errorCode"`
	ErrorMessage string `json:"errorMessage"`
}

func (s *businessToolServer) ExecuteBusinessTool(
	ctx context.Context,
	request *zhijianv1.ExecuteBusinessToolRequest,
) (*zhijianv1.ExecuteBusinessToolResponse, error) {
	requestID := request.GetRequestId()
	if requestID == "" {
		requestID = "business-tool"
	}
	lease := request.GetLease()
	if lease == nil || lease.GetUserId() == "" {
		return toolFailure(requestID, "LEASE_INVALID", "run lease is required"), nil
	}
	if err := validateBusinessToolLease(ctx, request.GetToolName(), lease); err != nil {
		return toolFailure(requestID, "LEASE_REJECTED", err.Error()), nil
	}
	if s.tools.Leases != nil {
		if err := s.tools.Leases.Validate(ctx, leaseauth.Record{
			RunID:          lease.GetRunId(),
			LeaseID:        lease.GetLeaseId(),
			Generation:     uint64(lease.GetLeaseGeneration()),
			UserPublicID:   lease.GetUserId(),
			SpacePublicID:  lease.GetSpaceId(),
			ConversationID: lease.GetConversationId(),
			ExpiresAt:      time.Unix(lease.GetExpiresAtUnix(), 0).UTC(),
		}); err != nil {
			return toolFailure(requestID, "LEASE_REJECTED", err.Error()), nil
		}
	}
	if s.tools.Spaces == nil {
		return toolFailure(requestID, "TOOL_UNAVAILABLE", "space service is unavailable"), nil
	}
	current, err := s.tools.Spaces.GetCurrentSpace(ctx, lease.GetUserId())
	if err != nil {
		return toolFailure(requestID, "ACTIVE_SPACE_UNAVAILABLE", "active space is unavailable"), nil
	}
	if lease.GetSpaceId() != "" && lease.GetSpaceId() != current.ID {
		return toolFailure(requestID, "LEASE_SPACE_MISMATCH", "run lease space is not active"), nil
	}

	argumentsHash, err := businessToolArgumentsHash(request.GetArgumentsJson())
	if err != nil {
		return toolFailure(requestID, "TOOL_ARGUMENTS_INVALID", "tool arguments are not valid JSON"), nil
	}
	if providedHash := strings.ToLower(strings.TrimSpace(request.GetArgumentsHash())); providedHash != "" {
		if !validBusinessToolHash(providedHash) || providedHash != argumentsHash {
			return toolFailure(
				requestID,
				"TOOL_ARGUMENTS_HASH_MISMATCH",
				"tool arguments hash does not match arguments",
			), nil
		}
	}
	idempotencyKey := strings.TrimSpace(request.GetIdempotencyKey())
	if businessToolRequiresIdempotency(request.GetToolName()) && idempotencyKey == "" {
		return toolFailure(
			requestID,
			"IDEMPOTENCY_KEY_REQUIRED",
			"write tool requires an idempotency key",
		), nil
	}
	if len(idempotencyKey) > 128 {
		return toolFailure(requestID, "IDEMPOTENCY_KEY_INVALID", "idempotency key is too long"), nil
	}

	respond := func(response *zhijianv1.ExecuteBusinessToolResponse) *zhijianv1.ExecuteBusinessToolResponse {
		return response
	}
	if idempotencyKey != "" {
		if s.tools.Idempotency == nil {
			return toolFailure(
				requestID,
				"IDEMPOTENCY_UNAVAILABLE",
				"tool idempotency service is unavailable",
			), nil
		}
		claim, claimErr := s.tools.Idempotency.Claim(
			ctx,
			lease.GetUserId(),
			idempotencyKey,
			"TOOL",
			businessToolIdempotencyPath(lease, request.GetToolName()),
			argumentsHash,
			businessToolIdempotencyTTL,
		)
		if claimErr != nil {
			switch {
			case errors.Is(claimErr, idempotency.ErrConflict):
				return toolFailure(
					requestID,
					"IDEMPOTENCY_CONFLICT",
					"idempotency key was used for different tool arguments",
				), nil
			case errors.Is(claimErr, idempotency.ErrInProgress):
				return toolFailure(
					requestID,
					"TOOL_OPERATION_RUNNING",
					"the same tool operation is still running",
				), nil
			default:
				return toolFailure(
					requestID,
					"IDEMPOTENCY_UNAVAILABLE",
					"tool idempotency service failed",
				), nil
			}
		}
		if !claim.Acquired {
			replayed, replayErr := replayBusinessToolResponse(requestID, claim.Snapshot)
			if replayErr != nil {
				return toolFailure(
					requestID,
					"IDEMPOTENCY_REPLAY_FAILED",
					"stored tool response is unavailable",
				), nil
			}
			return replayed, nil
		}
		respond = func(response *zhijianv1.ExecuteBusinessToolResponse) *zhijianv1.ExecuteBusinessToolResponse {
			snapshot := businessToolReplaySnapshot{
				ResultJSON:   response.GetResultJson(),
				IsError:      response.GetIsError(),
				ErrorCode:    response.GetErrorCode(),
				ErrorMessage: response.GetErrorMessage(),
			}
			body, err := json.Marshal(snapshot)
			if err != nil {
				return toolFailure(
					requestID,
					"IDEMPOTENCY_COMMIT_FAILED",
					"tool result could not be encoded",
				)
			}
			if err := s.tools.Idempotency.Complete(
				ctx,
				lease.GetUserId(),
				idempotencyKey,
				argumentsHash,
				idempotency.Snapshot{Status: 200, Body: body},
			); err != nil {
				return toolFailure(
					requestID,
					"IDEMPOTENCY_COMMIT_FAILED",
					"tool result could not be recorded; do not retry blindly",
				)
			}
			return response
		}
	}
	if request.GetToolName() == "plan_create" || request.GetToolName() == "plan_delete_confirm" {
		if s.tools.Approvals == nil {
			return respond(toolFailure(requestID, "APPROVAL_UNAVAILABLE", "approval service is unavailable")), nil
		}
		if request.GetApprovalSequence() < 1 {
			return respond(toolFailure(requestID, "APPROVAL_REQUIRED", "approval sequence is required")), nil
		}
		if err := s.tools.Approvals.Consume(
			ctx,
			lease.GetUserId(),
			lease.GetSpaceId(),
			lease.GetRunId(),
			int(request.GetApprovalSequence()),
			request.GetToolName(),
			[]byte(request.GetArgumentsJson()),
		); err != nil {
			return respond(toolFailure(requestID, approvalErrorCode(err), err.Error())), nil
		}
	}

	var result any
	switch request.GetToolName() {
	case "plan_query":
		result, err = s.executePlanQuery(ctx, lease.GetUserId(), request.GetArgumentsJson())
	case "wrongbook_query":
		result, err = s.executeWrongBookQuery(ctx, lease.GetUserId(), request.GetArgumentsJson())
	case "report_query":
		result, err = s.executeReportQuery(ctx, lease.GetUserId())
	case "plan_update":
		result, err = s.executePlanUpdate(ctx, lease.GetUserId(), request.GetArgumentsJson())
	case "target_date_update":
		result, err = s.executeTargetDateUpdate(
			ctx,
			lease.GetUserId(),
			current.ID,
			request.GetArgumentsJson(),
		)
	case "recite_article_create":
		result, err = s.executeReciteArticleCreate(ctx, lease.GetUserId(), request.GetArgumentsJson())
	case "recommendation_generate":
		result, err = s.executeRecommendationGenerate(
			ctx,
			lease.GetUserId(),
			request.GetArgumentsJson(),
			requestID,
		)
	case "plan_create":
		result, err = s.executePlanCreate(ctx, lease.GetUserId(), request.GetArgumentsJson())
	case "plan_delete_confirm":
		result, err = s.executePlanDelete(ctx, lease.GetUserId(), request.GetArgumentsJson())
	default:
		return respond(toolFailure(requestID, "TOOL_NOT_FOUND", "business tool is not registered")), nil
	}
	if err != nil {
		return respond(toolFailure(requestID, toolErrorCode(err), err.Error())), nil
	}
	encoded, err := json.Marshal(result)
	if err != nil {
		return respond(toolFailure(requestID, "TOOL_RESULT_ENCODING_FAILED", "encode tool result")), nil
	}
	return respond(&zhijianv1.ExecuteBusinessToolResponse{
		RequestId:  requestID,
		ResultJson: string(encoded),
	}), nil
}

func businessToolArgumentsHash(raw string) (string, error) {
	decoder := json.NewDecoder(strings.NewReader(raw))
	decoder.UseNumber()
	var value any
	if err := decoder.Decode(&value); err != nil {
		return "", err
	}
	var trailing any
	if err := decoder.Decode(&trailing); !errors.Is(err, io.EOF) {
		return "", errors.New("tool arguments contain trailing JSON")
	}
	var canonical bytes.Buffer
	encoder := json.NewEncoder(&canonical)
	encoder.SetEscapeHTML(false)
	if err := encoder.Encode(value); err != nil {
		return "", err
	}
	sum := sha256.Sum256(bytes.TrimSpace(canonical.Bytes()))
	return fmt.Sprintf("%x", sum[:]), nil
}

func validBusinessToolHash(value string) bool {
	if len(value) != 64 {
		return false
	}
	for _, r := range value {
		if (r < '0' || r > '9') && (r < 'a' || r > 'f') {
			return false
		}
	}
	return true
}

func businessToolRequiresIdempotency(toolName string) bool {
	switch toolName {
	case "plan_update",
		"target_date_update",
		"recite_article_create",
		"recommendation_generate",
		"plan_create",
		"plan_delete_confirm":
		return true
	default:
		return false
	}
}

func businessToolIdempotencyPath(lease *zhijianv1.RunLease, toolName string) string {
	sum := sha256.Sum256([]byte(lease.GetRunId() + "\x00" + toolName))
	return fmt.Sprintf("tool:%x", sum[:])
}

func replayBusinessToolResponse(
	requestID string,
	snapshot *idempotency.Snapshot,
) (*zhijianv1.ExecuteBusinessToolResponse, error) {
	if snapshot == nil || len(snapshot.Body) == 0 {
		return nil, errors.New("idempotency snapshot is empty")
	}
	var stored businessToolReplaySnapshot
	if err := json.Unmarshal(snapshot.Body, &stored); err != nil {
		return nil, err
	}
	return &zhijianv1.ExecuteBusinessToolResponse{
		RequestId:    requestID,
		ResultJson:   stored.ResultJSON,
		IsError:      stored.IsError,
		ErrorCode:    stored.ErrorCode,
		ErrorMessage: stored.ErrorMessage,
	}, nil
}

func approvalErrorCode(err error) string {
	switch {
	case errors.Is(err, approval.ErrExpired):
		return "APPROVAL_EXPIRED"
	case errors.Is(err, approval.ErrConsumed):
		return "APPROVAL_ALREADY_CONSUMED"
	case errors.Is(err, approval.ErrMismatch):
		return "APPROVAL_MISMATCH"
	case errors.Is(err, approval.ErrNotFound):
		return "APPROVAL_NOT_FOUND"
	default:
		return "APPROVAL_REJECTED"
	}
}

func validateBusinessToolLease(
	ctx context.Context,
	toolName string,
	lease *zhijianv1.RunLease,
) error {
	if lease.GetExpiresAtUnix() <= time.Now().UTC().Unix() {
		return errors.New("run lease has expired")
	}
	claims, ok := security.InternalClaimsFromContext(ctx)
	if !ok {
		return errors.New("verified internal claims are unavailable")
	}
	if claims.UserID != lease.GetUserId() ||
		claims.SpaceID != lease.GetSpaceId() ||
		claims.ConversationID != lease.GetConversationId() ||
		claims.RunID != lease.GetRunId() ||
		claims.LeaseID != lease.GetLeaseId() ||
		claims.Generation != lease.GetLeaseGeneration() {
		return errors.New("run lease does not match delegated claims")
	}
	allowed := map[string]struct{}{}
	for _, name := range lease.GetAllowedTools() {
		allowed[name] = struct{}{}
	}
	authorized := false
	if _, ok := allowed[toolName]; ok {
		authorized = true
	}
	switch toolName {
	case "plan_create":
		_, authorized = allowed["plan_generate"]
	case "plan_delete_confirm":
		_, authorized = allowed["plan_delete_preview"]
	}
	if !authorized {
		return errors.New("tool is not authorized by the run lease")
	}
	return nil
}

func (s *businessToolServer) executePlanQuery(
	ctx context.Context,
	actor string,
	raw string,
) (any, error) {
	if s.tools.Plans == nil {
		return nil, errors.New("plan service is unavailable")
	}
	var args planQueryArgs
	if err := decodeToolArgs(raw, &args); err != nil {
		return nil, err
	}
	var weekStart *time.Time
	now := time.Now().UTC()
	var view plan.WeekView
	var err error
	switch strings.ToUpper(strings.TrimSpace(args.Range)) {
	case "", "THIS_WEEK":
		value := startOfWeek(now)
		weekStart = &value
		view, err = s.tools.Plans.Week(ctx, actor, weekStart)
	case "LAST_7_DAYS":
		start := time.Date(now.Year(), now.Month(), now.Day(), 0, 0, 0, 0, time.UTC).
			AddDate(0, 0, -6)
		end := time.Date(now.Year(), now.Month(), now.Day(), 0, 0, 0, 0, time.UTC)
		view, err = s.tools.Plans.Range(ctx, actor, start, end)
	case "ALL":
		start := time.Date(now.Year(), now.Month(), now.Day(), 0, 0, 0, 0, time.UTC).
			AddDate(0, 0, -365)
		end := time.Date(now.Year(), now.Month(), now.Day(), 0, 0, 0, 0, time.UTC)
		view, err = s.tools.Plans.Range(ctx, actor, start, end)
	default:
		return nil, errors.New("unsupported plan query range")
	}
	if err != nil {
		return nil, err
	}
	limit := args.Limit
	if limit <= 0 || limit > 100 {
		limit = 20
	}
	statuses := make(map[string]struct{}, len(args.Statuses))
	for _, status := range args.Statuses {
		statuses[status] = struct{}{}
	}
	items := make([]map[string]any, 0, min(limit, len(view.Tasks)))
	for _, task := range view.Tasks {
		taskStatus := toolPlanStatus(task)
		if len(statuses) > 0 {
			if _, ok := statuses[taskStatus]; !ok {
				continue
			}
		}
		items = append(items, map[string]any{
			"planPublicId": task.PlanPublicID,
			"taskPublicId": task.PublicID,
			"title":        task.Title,
			"date":         task.Date.UTC().Format("2006-01-02"),
			"startTime":    task.StartTime,
			"endTime":      task.EndTime,
			"type":         task.Type,
			"note":         task.Note,
			"isCompleted":  task.IsCompleted,
			"status":       taskStatus,
		})
		if len(items) == limit {
			break
		}
	}
	return map[string]any{
		"weekStart": view.WeekStart.Format("2006-01-02"),
		"weekEnd":   view.WeekEnd.Format("2006-01-02"),
		"items":     items,
	}, nil
}

func (s *businessToolServer) executeWrongBookQuery(
	ctx context.Context,
	actor string,
	raw string,
) (any, error) {
	if s.tools.WrongBook == nil {
		return nil, errors.New("wrong-book service is unavailable")
	}
	var args wrongBookQueryArgs
	if err := decodeToolArgs(raw, &args); err != nil {
		return nil, err
	}
	if args.Limit <= 0 || args.Limit > 50 {
		args.Limit = 5
	}
	page, err := s.tools.WrongBook.List(ctx, actor, wrongbook.ListOptions{
		Limit: args.Limit,
		Tag:   args.KnowledgeTag,
	})
	if err != nil {
		return nil, err
	}
	items := make([]map[string]any, 0, len(page.Items))
	for _, item := range page.Items {
		items = append(items, map[string]any{
			"wrongBookPublicId": item.PublicID,
			"itemId":            item.ItemID,
			"knowledgeTag":      item.KnowledgeTag,
			"source":            item.Source,
			"sourceRecordId":    item.SourceRecordID,
			"questionText":      item.QuestionText,
			"wrongAnswer":       item.WrongAnswer,
			"correctAnswer":     item.CorrectAnswer,
			"note":              item.Note,
			"priority":          item.Priority,
			"errorCount":        item.ErrorCount,
		})
	}
	return map[string]any{"items": items}, nil
}

func (s *businessToolServer) executeReportQuery(
	ctx context.Context,
	actor string,
) (any, error) {
	if s.tools.Reports == nil {
		return nil, errors.New("report service is unavailable")
	}
	weekly, err := s.tools.Reports.Weekly(ctx, actor)
	if err != nil {
		return nil, err
	}
	return weekly, nil
}

func normalizeToolPlanUpdateStatus(raw string) (plan.Status, bool, error) {
	switch strings.ToUpper(strings.TrimSpace(raw)) {
	case "DONE", "COMPLETED":
		return plan.StatusCompleted, false, nil
	case "IN_PROGRESS":
		return plan.StatusInProgress, false, nil
	case "OVERDUE":
		return plan.StatusOverdue, false, nil
	case "PENDING":
		return plan.StatusPending, true, nil
	default:
		return "", false, plan.ErrInvalidStatus
	}
}

func (s *businessToolServer) executePlanUpdate(
	ctx context.Context,
	actor string,
	raw string,
) (any, error) {
	if s.tools.Plans == nil {
		return nil, errors.New("plan service is unavailable")
	}
	var args planUpdateArgs
	if err := decodeToolArgs(raw, &args); err != nil {
		return nil, err
	}
	var endDate *time.Time
	if args.EndDate != nil {
		parsed, err := time.Parse("2006-01-02", *args.EndDate)
		if err != nil {
			return nil, errors.New("endDate must use YYYY-MM-DD")
		}
		value := parsed.UTC()
		endDate = &value
	}
	var status *plan.Status
	allowInProgressFallback := false
	if args.Status != nil {
		value, fallback, statusErr := normalizeToolPlanUpdateStatus(*args.Status)
		if statusErr != nil {
			return nil, statusErr
		}
		status = &value
		allowInProgressFallback = fallback
	}
	updated, err := s.tools.Plans.Update(ctx, actor, args.PlanPublicID, plan.UpdateInput{
		Title:   args.Title,
		EndDate: endDate,
		Status:  status,
	})
	if err != nil && allowInProgressFallback && errors.Is(err, plan.ErrInvalidStatus) {
		inProgress := plan.StatusInProgress
		updated, err = s.tools.Plans.Update(ctx, actor, args.PlanPublicID, plan.UpdateInput{
			Title:   args.Title,
			EndDate: endDate,
			Status:  &inProgress,
		})
	}
	if err != nil {
		return nil, err
	}
	return updated, nil
}

func (s *businessToolServer) executeTargetDateUpdate(
	ctx context.Context,
	actor string,
	spaceID string,
	raw string,
) (any, error) {
	var args targetDateArgs
	if err := decodeToolArgs(raw, &args); err != nil {
		return nil, err
	}
	input := space.UpdateSpaceInput{}
	if args.ExamDate == nil && args.ClearTargetDate {
		input.ClearTargetDate = true
	} else if args.ExamDate == nil {
		return nil, errors.New("examDate or clearTargetDate is required")
	} else if args.ClearTargetDate {
		return nil, errors.New("examDate and clearTargetDate cannot both be set")
	} else {
		parsed, err := time.Parse("2006-01-02", *args.ExamDate)
		if err != nil {
			return nil, errors.New("examDate must use YYYY-MM-DD")
		}
		value := parsed.UTC()
		input.TargetDate = &value
	}
	updated, err := s.tools.Spaces.UpdateSpace(ctx, actor, spaceID, input)
	if err != nil {
		return nil, err
	}
	return updated, nil
}

func (s *businessToolServer) executeReciteArticleCreate(
	ctx context.Context,
	actor string,
	raw string,
) (any, error) {
	if s.tools.Recite == nil {
		return nil, errors.New("recite service is unavailable")
	}
	var args reciteArticleArgs
	if err := decodeToolArgs(raw, &args); err != nil {
		return nil, err
	}
	return s.tools.Recite.CreateArticle(ctx, actor, recite.CreateArticleInput{
		Title:      args.Title,
		Content:    args.Content,
		SourceType: recite.SourceManual,
	})
}

func (s *businessToolServer) executeRecommendationGenerate(
	ctx context.Context,
	actor string,
	raw string,
	requestID string,
) (any, error) {
	if s.tools.Recommendations == nil {
		return nil, errors.New("recommendation service is unavailable")
	}
	var args recommendationArgs
	if err := decodeToolArgs(raw, &args); err != nil {
		return nil, err
	}
	return s.tools.Recommendations.Generate(ctx, actor, recommendation.GenerateInput{
		KnowledgeTags:  args.KnowledgeTags,
		Count:          args.Count,
		Source:         args.Source,
		IdempotencyKey: "assistant:" + requestID,
	})
}

func (s *businessToolServer) executePlanCreate(
	ctx context.Context,
	actor string,
	raw string,
) (any, error) {
	if s.tools.Plans == nil {
		return nil, errors.New("plan service is unavailable")
	}
	var args planCreateArgs
	if err := decodeToolArgs(raw, &args); err != nil {
		return nil, err
	}
	start, err := time.Parse("2006-01-02", args.Draft.StartDate)
	if err != nil {
		return nil, errors.New("startDate must use YYYY-MM-DD")
	}
	end, err := time.Parse("2006-01-02", args.Draft.EndDate)
	if err != nil {
		return nil, errors.New("endDate must use YYYY-MM-DD")
	}
	nextStartByDate := make(map[string]int, len(args.Draft.Tasks))
	tasks := make([]plan.TaskInput, 0, len(args.Draft.Tasks))
	for _, item := range args.Draft.Tasks {
		date, parseErr := time.Parse("2006-01-02", item.Date)
		if parseErr != nil {
			return nil, errors.New("task date must use YYYY-MM-DD")
		}
		duration := item.DurationMinutes
		if duration < 15 {
			duration = 60
		} else if duration > 480 {
			duration = 480
		}
		dateKey := date.UTC().Format("2006-01-02")
		var startTimeStr, endTimeStr string
		if explicitStart, okStart := parseClockMinutes(item.StartTime); okStart {
			if explicitEnd, okEnd := parseClockMinutes(item.EndTime); okEnd && explicitStart < explicitEnd {
				startTimeStr = formatMinutes(explicitStart)
				endTimeStr = formatMinutes(explicitEnd)
				if explicitEnd > nextStartByDate[dateKey] {
					nextStartByDate[dateKey] = explicitEnd
				}
			}
		}
		if startTimeStr == "" {
			startMinutes, ok := nextStartByDate[dateKey]
			if !ok {
				startMinutes = 9 * 60
			}
			endMinutes := startMinutes + duration
			if endMinutes < 24*60 {
				startTimeStr = formatMinutes(startMinutes)
				endTimeStr = formatMinutes(endMinutes)
				nextStartByDate[dateKey] = endMinutes
			}
		}
		tasks = append(tasks, plan.TaskInput{
			Title:     item.Title,
			Date:      date.UTC(),
			StartTime: startTimeStr,
			EndTime:   endTimeStr,
			Type:      "STUDY",
			Note:      "",
		})
	}
	return s.tools.Plans.Create(ctx, actor, plan.CreateInput{
		Title:       args.Draft.Title,
		Description: "由知间 AI 根据当前学习目标生成",
		PlanType:    "AI_GENERATED",
		StartDate:   start.UTC(),
		EndDate:     end.UTC(),
		Status:      "",
		Source:      plan.SourceAI,
		IsLongTerm:  end.UTC().After(start.UTC()),
		Tasks:       tasks,
	})
}

func (s *businessToolServer) executePlanDelete(
	ctx context.Context,
	actor string,
	raw string,
) (any, error) {
	if s.tools.Plans == nil {
		return nil, errors.New("plan service is unavailable")
	}
	var args struct {
		PlanPublicID string `json:"planPublicId"`
	}
	if err := decodeToolArgs(raw, &args); err != nil {
		return nil, err
	}
	if err := s.tools.Plans.Delete(ctx, actor, args.PlanPublicID); err != nil {
		return nil, err
	}
	return map[string]any{"deleted": true, "planPublicId": args.PlanPublicID}, nil
}

func decodeToolArgs(raw string, destination any) error {
	decoder := json.NewDecoder(strings.NewReader(raw))
	decoder.DisallowUnknownFields()
	if err := decoder.Decode(destination); err != nil {
		return fmt.Errorf("invalid tool arguments: %w", err)
	}
	return nil
}

func toolFailure(
	requestID string,
	code string,
	message string,
) *zhijianv1.ExecuteBusinessToolResponse {
	return &zhijianv1.ExecuteBusinessToolResponse{
		RequestId:    requestID,
		IsError:      true,
		ErrorCode:    code,
		ErrorMessage: message,
	}
}

func toolErrorCode(err error) string {
	switch {
	case errors.Is(err, plan.ErrPlanNotFound),
		errors.Is(err, wrongbook.ErrNotFound),
		errors.Is(err, recommendation.ErrNotFound):
		return "TOOL_RESOURCE_NOT_FOUND"
	case errors.Is(err, plan.ErrNoActiveSpace),
		errors.Is(err, wrongbook.ErrNoActiveSpace),
		errors.Is(err, recommendation.ErrNoActiveSpace),
		errors.Is(err, report.ErrNoActiveSpace):
		return "NO_ACTIVE_SPACE"
	case errors.Is(err, recommendation.ErrGeneratorUnavailable):
		return "MODEL_UNAVAILABLE"
	default:
		return "TOOL_EXECUTION_FAILED"
	}
}

func startOfWeek(value time.Time) time.Time {
	value = time.Date(value.Year(), value.Month(), value.Day(), 0, 0, 0, 0, time.UTC)
	offset := (int(value.Weekday()) + 6) % 7
	return value.AddDate(0, 0, -offset)
}

func toolPlanStatus(task plan.Task) string {
	if task.IsCompleted {
		return "DONE"
	}
	if task.PlanStatus == plan.StatusOverdue {
		return "OVERDUE"
	}
	return "PENDING"
}

func formatMinutes(total int) string {
	hour := total / 60
	minute := total % 60
	return fmt.Sprintf("%02d:%02d", hour, minute)
}

func parseClockMinutes(raw string) (int, bool) {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return 0, false
	}
	parsed, err := time.Parse("15:04", trimmed)
	if err != nil {
		return 0, false
	}
	return parsed.Hour()*60 + parsed.Minute(), true
}
