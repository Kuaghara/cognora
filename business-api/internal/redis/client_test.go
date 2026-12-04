package redis

import (
	"context"
	"errors"
	"testing"
	"time"

	"github.com/alicebob/miniredis/v2"
	goredis "github.com/redis/go-redis/v9"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/config"
)

func newTestClient(t *testing.T) (*Client, *miniredis.Miniredis) {
	t.Helper()
	mr := miniredis.RunT(t)
	rdb := goredis.NewClient(&goredis.Options{Addr: mr.Addr()})
	t.Cleanup(func() { _ = rdb.Close() })
	cfg := config.RedisConfig{
		KeyPrefix:              "cognora:",
		ConversationContextTTL: config.Duration(45 * time.Minute),
		PhotoReferenceTTL:      config.Duration(30 * time.Minute),
		WSTicketTTL:            config.Duration(60 * time.Second),
		UserSpaceTTL:           config.Duration(20 * time.Minute),
		DedupTTL:               config.Duration(60 * time.Second),
	}
	return NewFromGoRedis(rdb, cfg), mr
}

func TestWSTicketOneTimeConsumeAndExpiry(t *testing.T) {
	client, mr := newTestClient(t)
	ctx := context.Background()

	want := WSTicket{UserID: "u1", SpaceID: "s1", Purpose: "recite"}
	if err := client.IssueWSTicket(ctx, "hash1", want); err != nil {
		t.Fatalf("IssueWSTicket() error = %v", err)
	}
	got, err := client.ConsumeWSTicket(ctx, "hash1")
	if err != nil || got != want {
		t.Fatalf("ConsumeWSTicket() = (%+v, %v), want %+v", got, err, want)
	}
	if _, err := client.ConsumeWSTicket(ctx, "hash1"); !errors.Is(err, apperr.ErrWSTicketInvalid) {
		t.Fatalf("second consume error = %v, want ErrWSTicketInvalid", err)
	}

	if err := client.IssueWSTicket(ctx, "hash2", want); err != nil {
		t.Fatalf("IssueWSTicket(hash2) error = %v", err)
	}
	mr.FastForward(61 * time.Second)
	if _, err := client.ConsumeWSTicket(ctx, "hash2"); !errors.Is(err, apperr.ErrWSTicketInvalid) {
		t.Fatalf("expired consume error = %v, want ErrWSTicketInvalid", err)
	}
}

func TestPhotoRefLifecycleAnd30mTTL(t *testing.T) {
	client, mr := newTestClient(t)
	ctx := context.Background()

	want := PhotoRef{
		ProblemRecordID:   "p1",
		JudgeSessionID:    "j1",
		QuestionText:      "1+1=?",
		ReferenceAnswer:   "2",
		ReferenceAnalysis: "basic addition",
		KnowledgeTags:     []string{"math"},
		ResultSource:      "SERVER_AI",
	}
	if err := client.SetPhotoRef(ctx, "j1", want); err != nil {
		t.Fatalf("SetPhotoRef() error = %v", err)
	}
	got, err := client.GetPhotoRef(ctx, "j1")
	if err != nil || got.ReferenceAnswer != "2" {
		t.Fatalf("GetPhotoRef() = (%+v, %v)", got, err)
	}
	if err := client.DelPhotoRef(ctx, "j1"); err != nil {
		t.Fatalf("DelPhotoRef() error = %v", err)
	}
	if _, err := client.GetPhotoRef(ctx, "j1"); !errors.Is(err, apperr.ErrPhotoRefExpired) {
		t.Fatalf("after DelPhotoRef error = %v, want ErrPhotoRefExpired", err)
	}

	if err := client.SetPhotoRef(ctx, "j2", want); err != nil {
		t.Fatalf("SetPhotoRef(j2) error = %v", err)
	}
	mr.FastForward(31 * time.Minute)
	if _, err := client.GetPhotoRef(ctx, "j2"); !errors.Is(err, apperr.ErrPhotoRefExpired) {
		t.Fatalf("expired GetPhotoRef error = %v, want ErrPhotoRefExpired", err)
	}
}

func TestDedupAcquireAndLuaTokenRelease(t *testing.T) {
	client, _ := newTestClient(t)
	ctx := context.Background()

	ok, err := client.AcquireDedup(ctx, "u1", "k1", "tok-A")
	if err != nil || !ok {
		t.Fatalf("first AcquireDedup = (%v, %v), want true", ok, err)
	}
	ok, err = client.AcquireDedup(ctx, "u1", "k1", "tok-B")
	if err != nil || ok {
		t.Fatalf("duplicate AcquireDedup = (%v, %v), want false", ok, err)
	}
	// Wrong token must NOT delete the key.
	released, err := client.ReleaseDedup(ctx, "u1", "k1", "tok-B")
	if err != nil || released {
		t.Fatalf("wrong-token ReleaseDedup = (%v, %v), want false", released, err)
	}
	released, err = client.ReleaseDedup(ctx, "u1", "k1", "tok-A")
	if err != nil || !released {
		t.Fatalf("matching-token ReleaseDedup = (%v, %v), want true", released, err)
	}
	ok, err = client.AcquireDedup(ctx, "u1", "k1", "tok-C")
	if err != nil || !ok {
		t.Fatalf("re-acquire after release = (%v, %v), want true", ok, err)
	}
}

func TestCachesAndRateLimit(t *testing.T) {
	client, mr := newTestClient(t)
	ctx := context.Background()

	if err := client.SetConvCtx(ctx, "c1", ConvCtx{ConversationID: "c1", Summary: "sum"}); err != nil {
		t.Fatalf("SetConvCtx() error = %v", err)
	}
	gotConv, hit, err := client.GetConvCtx(ctx, "c1")
	if err != nil || !hit || gotConv.Summary != "sum" {
		t.Fatalf("GetConvCtx() = (%+v, %v, %v)", gotConv, hit, err)
	}
	if err := client.DelConvCtx(ctx, "c1"); err != nil {
		t.Fatalf("DelConvCtx() error = %v", err)
	}
	if _, hit, _ := client.GetConvCtx(ctx, "c1"); hit {
		t.Fatalf("expected conv cache miss after DelConvCtx")
	}

	if err := client.SetUserSpace(ctx, "u1", UserSpaceCache{SpacePublicID: "s1"}); err != nil {
		t.Fatalf("SetUserSpace() error = %v", err)
	}
	gotSpace, hit, err := client.GetUserSpace(ctx, "u1")
	if err != nil || !hit || gotSpace.SpacePublicID != "s1" {
		t.Fatalf("GetUserSpace() = (%+v, %v, %v)", gotSpace, hit, err)
	}
	if err := client.DelUserSpace(ctx, "u1"); err != nil {
		t.Fatalf("DelUserSpace() error = %v", err)
	}

	for i := 1; i <= 2; i++ {
		allowed, count, err := client.AllowRate(ctx, BucketOCR, "u1", "m", 2, time.Minute)
		if err != nil || !allowed || count != int64(i) {
			t.Fatalf("AllowRate #%d = (%v, %d, %v)", i, allowed, count, err)
		}
	}
	allowed, count, err := client.AllowRate(ctx, BucketOCR, "u1", "m", 2, time.Minute)
	if err != nil || allowed || count != 3 {
		t.Fatalf("3rd AllowRate = (%v, %d, %v), want denied at 3", allowed, count, err)
	}
	mr.FastForward(61 * time.Second)
	allowed, _, err = client.AllowRate(ctx, BucketOCR, "u1", "m", 2, time.Minute)
	if err != nil || !allowed {
		t.Fatalf("AllowRate after window expiry = (%v, %v), want allowed", allowed, err)
	}
}
