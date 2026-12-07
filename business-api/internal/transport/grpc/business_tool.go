package grpctransport

import (
	"context"
	"errors"
	"slices"
	"strconv"
	"strings"

	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"

	cognorav1 "github.com/Kuaghara/cognora/api/proto/gen/go/cognora/v1"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/security"
)

// 反向 gRPC 仅允许 3 个只读查询 + 4 个低风险 AUTO 写工具；审批写工具严禁暴露于此。
var permittedTools = map[string]bool{
	"plan_query":              true,
	"wrongbook_query":         true,
	"report_query":            true,
	"plan_update":             true,
	"target_date_update":      true,
	"recite_article_create":   true,
	"recommendation_generate": true,
}

// ToolCommand 为与 protobuf 隔离的反向业务工具内部命令。
type ToolCommand struct {
	RequestID      string
	RunID          string
	UserID         string
	SpaceID        string
	ToolName       string
	ArgumentsJSON  string
	IdempotencyKey string
	ArgumentsHash  string
}

// ToolOutcome 表示内部业务工具执行结果。
type ToolOutcome struct {
	ResultJSON   string
	IsError      bool
	ErrorCode    string
	ErrorMessage string
}

// ToolExecutor 是供 Phase 3C internal/tool 实现的窄执行接口。
type ToolExecutor interface {
	Execute(ctx context.Context, cmd ToolCommand) (ToolOutcome, error)
}

// BusinessToolServer 实现 Python -> Go 反向业务工具 gRPC 入口。
type BusinessToolServer struct {
	cognorav1.UnimplementedBusinessToolServiceServer
	exec ToolExecutor
}

// NewBusinessToolServer 构造反向工具 gRPC 适配器。
func NewBusinessToolServer(exec ToolExecutor) *BusinessToolServer {
	return &BusinessToolServer{exec: exec}
}

// PingBusinessTool 响应反向工具通道探活请求。
func (s *BusinessToolServer) PingBusinessTool(
	_ context.Context,
	req *cognorav1.PingBusinessToolRequest,
) (*cognorav1.PingBusinessToolResponse, error) {
	return &cognorav1.PingBusinessToolResponse{
		RequestId: req.GetRequestId(),
		Service:   "business-api",
		Status:    "ok",
	}, nil
}

// ExecuteBusinessTool 严格遵循三步模板：校验入参与权限 -> 调内部执行器 -> 转响应或 status.Error。
func (s *BusinessToolServer) ExecuteBusinessTool(
	ctx context.Context,
	req *cognorav1.ExecuteBusinessToolRequest,
) (*cognorav1.ExecuteBusinessToolResponse, error) {
	cmd, err := buildToolCommand(ctx, req)
	if err != nil {
		return nil, err
	}
	if s.exec == nil {
		return nil, status.Error(codes.Unimplemented, "business tool executor is not wired")
	}

	outcome, err := s.exec.Execute(ctx, cmd)
	if err != nil {
		return mapToolExecError(cmd.RequestID, err)
	}
	return &cognorav1.ExecuteBusinessToolResponse{
		RequestId:    cmd.RequestID,
		ResultJson:   outcome.ResultJSON,
		IsError:      outcome.IsError,
		ErrorCode:    outcome.ErrorCode,
		ErrorMessage: outcome.ErrorMessage,
	}, nil
}

func buildToolCommand(
	ctx context.Context,
	req *cognorav1.ExecuteBusinessToolRequest,
) (ToolCommand, error) {
	reqID := strings.TrimSpace(req.GetRequestId())
	toolName := strings.TrimSpace(req.GetToolName())
	if reqID == "" || toolName == "" {
		return ToolCommand{}, status.Error(codes.InvalidArgument, "request_id and tool_name are required")
	}
	if !permittedTools[toolName] {
		return ToolCommand{}, status.Error(codes.PermissionDenied, "tool is not permitted on BusinessToolService")
	}
	claims, ok := security.DelegatedFrom(ctx)
	if !ok || strings.TrimSpace(claims.UserID) == "" {
		return ToolCommand{}, status.Error(codes.Unauthenticated, "delegated user identity missing")
	}
	// 强制要求委托令牌显式声明允许工具列表，阻断 APPROVAL_SUMMARY 等无工具令牌越权调用。
	if len(claims.AllowedTools) == 0 || !slices.Contains(claims.AllowedTools, toolName) {
		return ToolCommand{}, status.Error(codes.PermissionDenied, "tool not allowed by delegated token")
	}
	return ToolCommand{
		RequestID:      reqID,
		RunID:          strings.TrimSpace(req.GetRunId()),
		UserID:         claims.UserID,
		SpaceID:        claims.SpaceID,
		ToolName:       toolName,
		ArgumentsJSON:  req.GetArgumentsJson(),
		IdempotencyKey: strings.TrimSpace(req.GetIdempotencyKey()),
		ArgumentsHash:  strings.TrimSpace(req.GetArgumentsHash()),
	}, nil
}

func mapToolExecError(reqID string, err error) (*cognorav1.ExecuteBusinessToolResponse, error) {
	var bizErr *apperr.Error
	if errors.As(err, &bizErr) && bizErr.HTTPStatus < 500 {
		// 业务校验拒绝返回 OK gRPC 状态并在响应体标记 IsError=true，供模型自纠。
		return &cognorav1.ExecuteBusinessToolResponse{
			RequestId:    reqID,
			IsError:      true,
			ErrorCode:    strconv.Itoa(bizErr.Code),
			ErrorMessage: bizErr.Message,
		}, nil
	}
	return nil, status.Error(codes.Internal, "business tool execution failed")
}
