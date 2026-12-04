package tool_test

import (
	"context"
	"encoding/json"
	"errors"
	"strings"
	"testing"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/ai/aifake"
	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/plan"
	"github.com/Kuaghara/cognora/business-api/internal/plan/planfake"
	"github.com/Kuaghara/cognora/business-api/internal/recite"
	"github.com/Kuaghara/cognora/business-api/internal/recite/recitefake"
	"github.com/Kuaghara/cognora/business-api/internal/recommendation"
	"github.com/Kuaghara/cognora/business-api/internal/recommendation/recommendationfake"
	"github.com/Kuaghara/cognora/business-api/internal/redis/redisfake"
	"github.com/Kuaghara/cognora/business-api/internal/report"
	"github.com/Kuaghara/cognora/business-api/internal/report/reportfake"
	"github.com/Kuaghara/cognora/business-api/internal/space"
	"github.com/Kuaghara/cognora/business-api/internal/space/spacefake"
	"github.com/Kuaghara/cognora/business-api/internal/tool"
	"github.com/Kuaghara/cognora/business-api/internal/user"
	"github.com/Kuaghara/cognora/business-api/internal/user/userfake"
	"github.com/Kuaghara/cognora/business-api/internal/wrongbook"
	"github.com/Kuaghara/cognora/business-api/internal/wrongbook/wrongbookfake"
)

type toolEnv struct {
	svc      *tool.Service
	spaceID  string
	planID   string
	clk      *cognorautil.FixedClock
	spaceSvc *space.Service
}

type spaceAdapter struct{ s *space.Service }

func (a spaceAdapter) ResolveActiveSpace(ctx context.Context, uid string) (string, error) {
	return a.s.ResolveActiveSpaceID(ctx, uid)
}

func (a spaceAdapter) ResolveActiveSpaceID(ctx context.Context, uid string) (string, error) {
	return a.s.ResolveActiveSpaceID(ctx, uid)
}

func (a spaceAdapter) ResolveSpace(ctx context.Context, uid, sid string) (space.ResolvedSpace, error) {
	return a.s.ResolveSpace(ctx, uid, sid)
}

func newToolEnv(t *testing.T) *toolEnv {
	t.Helper()
	ctx := context.Background()
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 10, 0, 0, 0, time.UTC)}
	uRepo := userfake.New()
	if _, err := uRepo.Create(ctx, user.User{
		PublicID:     "usr-1",
		Username:     "student1",
		PasswordHash: "hash",
		DisplayName:  "测试同学",
	}); err != nil {
		t.Fatal(err)
	}
	spRepo := spacefake.New()
	spSvc := space.NewService(space.Deps{
		Repo:  spRepo,
		Users: uRepo,
		Cache: redisfake.New(clk),
		Clock: clk,
	})
	sp, err := spSvc.CreateAndActivate(ctx, "usr-1", space.CreateInput{
		Name:         "考研空间",
		TemplateType: "考研",
	})
	if err != nil {
		t.Fatal(err)
	}
	spAdp := spaceAdapter{s: spSvc}

	planRepo := planfake.New()
	planSvc := plan.NewService(plan.Deps{Repo: planRepo, Spaces: spAdp, Clock: clk})
	createdPlan, err := planSvc.CreatePlanWithTasks(ctx, "usr-1", plan.CreateInput{
		Title:     "高数冲刺",
		PlanType:  "STUDY",
		StartDate: time.Date(2026, 12, 4, 0, 0, 0, 0, time.UTC),
		EndDate:   time.Date(2026, 12, 10, 0, 0, 0, 0, time.UTC),
	})
	if err != nil {
		t.Fatal(err)
	}

	wbSvc := buildWrongBookSvc(t, ctx, spAdp, clk)
	repSvc, reciteSvc, recSvc := buildContentSvcs(t, sp.PublicID, spAdp, clk)

	svc := tool.NewService(tool.Deps{
		Spaces:     spSvc,
		Plans:      planSvc,
		WrongBooks: wbSvc,
		Reports:    repSvc,
		Recite:     reciteSvc,
		Recommends: recSvc,
	})
	return &toolEnv{
		svc:      svc,
		spaceID:  sp.PublicID,
		planID:   createdPlan.PublicID,
		clk:      clk,
		spaceSvc: spSvc,
	}
}

func buildWrongBookSvc(
	t *testing.T,
	ctx context.Context,
	spAdp spaceAdapter,
	clk cognorautil.Clock,
) *wrongbook.Service {
	t.Helper()
	wbRepo := wrongbookfake.New()
	wbRepo.SetUserNumber("usr-1", 12)
	wbSvc, err := wrongbook.NewService(wrongbook.Deps{Repo: wbRepo, Spaces: spAdp, Clock: clk})
	if err != nil {
		t.Fatal(err)
	}
	if _, err := wbSvc.AddManual(ctx, "usr-1", wrongbook.ManualAddIn{
		KnowledgeTag: "极限",
		QuestionText: "求 sin(x)/x 极限",
		Priority:     5,
	}); err != nil {
		t.Fatal(err)
	}
	return wbSvc
}

func buildContentSvcs(
	t *testing.T,
	spaceID string,
	spAdp spaceAdapter,
	clk cognorautil.Clock,
) (*report.Service, *recite.Service, *recommendation.Service) {
	t.Helper()
	repRepo := reportfake.New()
	repRepo.SetActiveSpace("usr-1", spaceID)
	repSvc, err := report.NewService(report.Deps{Repo: repRepo, Spaces: spAdp, Clock: clk})
	if err != nil {
		t.Fatal(err)
	}
	reciteRepo := recitefake.New()
	reciteSvc, err := recite.NewService(recite.Deps{Repo: reciteRepo, Spaces: spAdp, Clock: clk})
	if err != nil {
		t.Fatal(err)
	}
	aiSvc := aifake.New()
	aiSvc.RecResp = ai.RecommendResp{
		Source: "AI",
		Items: []ai.RecommendItem{{
			Question:      "求 lim(x->0) (1-cos x)/x^2",
			AnswerText:    "1/2",
			KnowledgeTags: []string{"极限"},
			Reason:        "巩固等价无穷小",
			Priority:      4,
		}},
	}
	recRepo := recommendationfake.New(clk)
	recRepo.SetActiveSpace("usr-1", spaceID)
	recSvc, err := recommendation.NewService(recommendation.Deps{
		Repo:   recRepo,
		Spaces: spAdp,
		AI:     aiSvc,
		Clock:  clk,
	})
	if err != nil {
		t.Fatal(err)
	}
	return repSvc, reciteSvc, recSvc
}

func TestToolDispatcherAllSevenPermittedTools(t *testing.T) {
	ctx := context.Background()
	env := newToolEnv(t)

	cases := []struct {
		name     string
		toolName string
		args     string
		wantSub  string
	}{
		{
			name:     "plan_query 只读查询计划",
			toolName: tool.ToolPlanQuery,
			args:     `{"range":"ALL","limit":10}`,
			wantSub:  "高数冲刺",
		},
		{
			name:     "wrongbook_query 只读查询错题",
			toolName: tool.ToolWrongBookQuery,
			args:     `{"sort":"PRIORITY","knowledgeTag":"极限","limit":5}`,
			wantSub:  "sin(x)/x",
		},
		{
			name:     "report_query 只读查询近 7 天周报",
			toolName: tool.ToolReportQuery,
			args:     `{"range":"LAST_7_DAYS"}`,
			wantSub:  `"weekStart"`,
		},
		{
			name:     "plan_update 低风险修改计划",
			toolName: tool.ToolPlanUpdate,
			args:     `{"planPublicId":"` + env.planID + `","title":"高数终极冲刺","status":"IN_PROGRESS"}`,
			wantSub:  "高数终极冲刺",
		},
		{
			name:     "target_date_update 修改考试倒计时",
			toolName: tool.ToolTargetDateUpdate,
			args:     `{"examDate":"2026-12-20"}`,
			wantSub:  "2026-12-20",
		},
		{
			name:     "recite_article_create 新建背诵文章",
			toolName: tool.ToolReciteCreate,
			args:     `{"title":"政治核心背诵","content":"实践是检验真理的唯一标准。"}`,
			wantSub:  "政治核心背诵",
		},
		{
			name:     "recommendation_generate 生成推荐练习",
			toolName: tool.ToolRecommendGen,
			args:     `{"knowledgeTags":["极限"],"count":1,"source":"AI"}`,
			wantSub:  "1-cos x",
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			out, err := env.svc.Execute(ctx, tool.Command{
				RequestID:     "req-1",
				UserID:        "usr-1",
				SpaceID:       env.spaceID,
				ToolName:      tc.toolName,
				ArgumentsJSON: tc.args,
			})
			if err != nil {
				t.Fatalf("Execute() err = %v", err)
			}
			if out.IsError {
				t.Fatalf("unexpected tool rejection: code=%s msg=%s", out.ErrorCode, out.ErrorMessage)
			}
			if !strings.Contains(out.ResultJSON, tc.wantSub) || !json.Valid([]byte(out.ResultJSON)) {
				t.Fatalf("unexpected result JSON: %s", out.ResultJSON)
			}
		})
	}
}

func TestToolDispatcherRejectsForbiddenAndInvalidCalls(t *testing.T) {
	ctx := context.Background()
	env := newToolEnv(t)

	t.Run("缺失用户身份返回 4010", func(t *testing.T) {
		_, err := env.svc.Execute(ctx, tool.Command{ToolName: tool.ToolPlanQuery})
		if !errors.Is(err, apperr.ErrUnauthenticated) {
			t.Fatalf("err = %v, want ErrUnauthenticated", err)
		}
	})

	t.Run("指定非激活学习空间返回 4091 防止跨空间误操作", func(t *testing.T) {
		isoEnv := newToolEnv(t)
		inactiveID := isoEnv.spaceID
		if _, err := isoEnv.spaceSvc.CreateAndActivate(ctx, "usr-1", space.CreateInput{
			Name:         "英语四六级空间",
			TemplateType: "四六级",
		}); err != nil {
			t.Fatal(err)
		}
		out, err := isoEnv.svc.Execute(ctx, tool.Command{
			RequestID:     "req-inactive",
			UserID:        "usr-1",
			SpaceID:       inactiveID,
			ToolName:      tool.ToolPlanQuery,
			ArgumentsJSON: `{"range":"ALL"}`,
		})
		if err != nil {
			t.Fatalf("expected structured 4091 rejection, got err = %v", err)
		}
		if !out.IsError || out.ErrorCode != "4091" {
			t.Fatalf("outcome = %+v, want IsError=true ErrorCode=4091", out)
		}
	})

	cases := []struct {
		name     string
		toolName string
		spaceID  string
		args     string
		wantCode string
	}{
		{
			name:     "高风险审批工具 plan_create 严禁通过反向 gRPC 执行",
			toolName: "plan_create",
			spaceID:  env.spaceID,
			args:     `{}`,
			wantCode: "4030",
		},
		{
			name:     "高风险审批工具 plan_delete_confirm 严禁通过反向 gRPC 执行",
			toolName: "plan_delete_confirm",
			spaceID:  env.spaceID,
			args:     `{}`,
			wantCode: "4030",
		},
		{
			name:     "未知字段触发 4000 业务拒绝供模型自纠",
			toolName: tool.ToolPlanQuery,
			spaceID:  env.spaceID,
			args:     `{"unknownField":123}`,
			wantCode: "4000",
		},
		{
			name:     "跨空间/不存在空间触发 4040 业务拒绝",
			toolName: tool.ToolPlanQuery,
			spaceID:  "non-existent-space",
			args:     `{"range":"ALL"}`,
			wantCode: "4040",
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			out, err := env.svc.Execute(ctx, tool.Command{
				RequestID:     "req-bad",
				UserID:        "usr-1",
				SpaceID:       tc.spaceID,
				ToolName:      tc.toolName,
				ArgumentsJSON: tc.args,
			})
			if err != nil {
				t.Fatalf("expected structured IsError outcome, got err = %v", err)
			}
			if !out.IsError || out.ErrorCode != tc.wantCode {
				t.Fatalf("outcome = %+v, want IsError=true ErrorCode=%s", out, tc.wantCode)
			}
		})
	}
}
