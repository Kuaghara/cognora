package composition

import (
	"context"
	"testing"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/redis/redisfake"
	"github.com/Kuaghara/cognora/business-api/internal/space"
	"github.com/Kuaghara/cognora/business-api/internal/space/spacefake"
	"github.com/Kuaghara/cognora/business-api/internal/user"
	"github.com/Kuaghara/cognora/business-api/internal/user/userfake"
)

func TestSpaceAdapterPopulatesAndServesRedisHotCache(t *testing.T) {
	ctx := context.Background()
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)}
	uRepo := userfake.New()
	u1, err := uRepo.Create(ctx, user.User{PublicID: "usr-cache-1", Username: "u_cache"})
	if err != nil {
		t.Fatal(err)
	}
	spRepo := spacefake.New()
	rCache := redisfake.New(clk)
	spSvc := space.NewService(space.Deps{
		Repo: spRepo, Users: uRepo, Cache: rCache, Clock: clk,
	})
	sp, err := spSvc.CreateAndActivate(ctx, u1.PublicID, space.CreateInput{
		Name: "缓存空间", TemplateType: "考研", Goal: "冲刺",
	})
	if err != nil {
		t.Fatal(err)
	}
	if _, err := spSvc.UpdatePersona(ctx, u1.PublicID, sp.PublicID, space.PersonaInput{
		AssistantName: "热缓存助教", Bio: "高效",
	}); err != nil {
		t.Fatal(err)
	}
	if _, hit, _ := rCache.GetUserSpace(ctx, u1.PublicID); hit {
		t.Fatal("expected cold cache after persona update")
	}

	adp := spaceAdapter{svc: spSvc}
	gotID, err := adp.ResolveActiveSpace(ctx, u1.PublicID)
	if err != nil || gotID != sp.PublicID {
		t.Fatalf("ResolveActiveSpace() = (%q, %v), want %q", gotID, err, sp.PublicID)
	}
	cached, hit, err := rCache.GetUserSpace(ctx, u1.PublicID)
	if err != nil || !hit || cached.SpacePublicID != sp.PublicID || cached.UserID == 0 || cached.SpaceID == 0 {
		t.Fatalf("expected populated Redis user_space cache, got (%+v, hit=%v, err=%v)", cached, hit, err)
	}

	info, err := adp.LoadSpace(ctx, u1.PublicID, "")
	if err != nil {
		t.Fatalf("LoadSpace() err = %v", err)
	}
	if info.SpacePublicID != sp.PublicID || info.AssistantName != "热缓存助教" || info.UserID == 0 || info.SpaceID == 0 {
		t.Fatalf("unexpected SpaceInfo from hot cache: %+v", info)
	}
}
