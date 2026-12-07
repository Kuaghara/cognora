package tool

import (
	"context"
	"encoding/json"
	"errors"
	"log/slog"
	"strconv"
	"strings"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
)

// Deps 汇总 7 个反向业务工具分发器所需的各领域服务窄接口。
type Deps struct {
	Spaces     SpacePort
	Plans      PlanPort
	WrongBooks WrongBookPort
	Reports    ReportPort
	Recite     RecitePort
	Recommends RecommendPort
	Logger     *slog.Logger
}

// Service 负责校验工具白名单、用户/空间归属权限并分发执行 7 个反向业务工具。
type Service struct {
	spaces     SpacePort
	plans      PlanPort
	wrongBooks WrongBookPort
	reports    ReportPort
	recite     RecitePort
	recommends RecommendPort
	logger     *slog.Logger
}

// NewService 构造反向业务工具分发服务。
func NewService(d Deps) *Service {
	logger := d.Logger
	if logger == nil {
		logger = slog.Default()
	}
	return &Service{
		spaces:     d.Spaces,
		plans:      d.Plans,
		wrongBooks: d.WrongBooks,
		reports:    d.Reports,
		recite:     d.Recite,
		recommends: d.Recommends,
		logger:     logger,
	}
}

// Execute 执行单个白名单业务工具：先做身份与空间归属预检，再按工具名路由；
// 4xx 业务拒绝统一转为 Outcome{IsError: true, ErrorCode} 并返回 nil error，5xx 异常直接上抛。
func (s *Service) Execute(ctx context.Context, cmd Command) (Outcome, error) {
	actor := strings.TrimSpace(cmd.UserID)
	if actor == "" {
		return Outcome{}, apperr.ErrUnauthenticated
	}
	name := strings.TrimSpace(cmd.ToolName)
	if !IsPermitted(name) {
		return rejectOutcome(apperr.Forbidden("工具不在允许的反向工具白名单内")), nil
	}
	if s.spaces == nil {
		return Outcome{}, apperr.Internal(errors.New("tool space port is not wired"))
	}
	resolved, err := s.spaces.ResolveSpace(ctx, actor, strings.TrimSpace(cmd.SpaceID))
	if err != nil {
		return wrapExecErr(err)
	}
	if !resolved.IsActive {
		return rejectOutcome(apperr.ErrNoActiveSpace), nil
	}

	payload, err := s.dispatch(ctx, name, actor, resolved.SpacePublicID, cmd.ArgumentsJSON)
	if err != nil {
		return wrapExecErr(err)
	}
	raw, err := json.Marshal(payload)
	if err != nil {
		return Outcome{}, apperr.Internal(err)
	}
	return Outcome{ResultJSON: string(raw)}, nil
}

func (s *Service) dispatch(
	ctx context.Context,
	name, actor, spaceID, argsJSON string,
) (any, error) {
	switch name {
	case ToolPlanQuery:
		return s.execPlanQuery(ctx, actor, argsJSON)
	case ToolWrongBookQuery:
		return s.execWrongQuery(ctx, actor, argsJSON)
	case ToolReportQuery:
		return s.execReportQuery(ctx, actor, spaceID, argsJSON)
	case ToolPlanUpdate:
		return s.execPlanUpdate(ctx, actor, argsJSON)
	case ToolTargetDateUpdate:
		return s.execTargetDate(ctx, actor, spaceID, argsJSON)
	case ToolReciteCreate:
		return s.execReciteCreate(ctx, actor, argsJSON)
	case ToolRecommendGen:
		return s.execRecommendGen(ctx, actor, spaceID, argsJSON)
	default:
		return nil, apperr.Forbidden("工具不在允许的反向工具白名单内")
	}
}

func wrapExecErr(err error) (Outcome, error) {
	var bizErr *apperr.Error
	if errors.As(err, &bizErr) && bizErr.HTTPStatus < 500 {
		return rejectOutcome(bizErr), nil
	}
	return Outcome{}, err
}

func rejectOutcome(err *apperr.Error) Outcome {
	return Outcome{
		IsError:      true,
		ErrorCode:    strconv.Itoa(err.Code),
		ErrorMessage: err.Message,
	}
}
