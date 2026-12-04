package redisfake

import (
	"context"
	"errors"
	"testing"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/redis"
)

func TestFakeParityAcrossSixScenarios(t *testing.T) {
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)}
	fake := New(clk)
	ctx := context.Background()

	if err := fake.IssueWSTicket(ctx, "h1", redis.WSTicket{UserID: "u1"}); err != nil {
		t.Fatal(err)
	}
	if _, err := fake.ConsumeWSTicket(ctx, "h1"); err != nil {
		t.Fatal(err)
	}
	if _, err := fake.ConsumeWSTicket(ctx, "h1"); !errors.Is(err, apperr.ErrWSTicketInvalid) {
		t.Fatalf("expected 4012 on replay, got %v", err)
	}

	if err := fake.SetPhotoRef(ctx, "s1", redis.PhotoRef{ReferenceAnswer: "42"}); err != nil {
		t.Fatal(err)
	}
	clk.Advance(31 * time.Minute)
	if _, err := fake.GetPhotoRef(ctx, "s1"); !errors.Is(err, apperr.ErrPhotoRefExpired) {
		t.Fatalf("expected 4094 after 31m, got %v", err)
	}

	ok, _ := fake.AcquireDedup(ctx, "u1", "k", "t1")
	if !ok {
		t.Fatalf("expected dedup acquire success")
	}
	if rel, _ := fake.ReleaseDedup(ctx, "u1", "k", "wrong"); rel {
		t.Fatalf("wrong token must not release")
	}
	if rel, _ := fake.ReleaseDedup(ctx, "u1", "k", "t1"); !rel {
		t.Fatalf("matching token must release")
	}

	if ok, _, _ := fake.AllowRate(ctx, redis.BucketAI, "u1", "m", 1, time.Minute); !ok {
		t.Fatalf("first rate call should pass")
	}
	if ok, _, _ := fake.AllowRate(ctx, redis.BucketAI, "u1", "m", 1, time.Minute); ok {
		t.Fatalf("second rate call should fail")
	}
}
