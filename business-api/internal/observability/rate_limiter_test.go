package observability

import (
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

type fakeClock struct {
	mu  sync.Mutex
	now time.Time
}

func (c *fakeClock) Now() time.Time {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.now
}

func (c *fakeClock) Advance(duration time.Duration) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.now = c.now.Add(duration)
}

func TestTokenBucketLimiterUsesDefaultRate(t *testing.T) {
	limiter, err := NewTokenBucketLimiter(TokenBucketOptions{})
	if err != nil {
		t.Fatalf("NewTokenBucketLimiter() error = %v", err)
	}
	if limiter.ratePerSecond != DefaultRateLimitRPS {
		t.Fatalf("rate = %v, want %d", limiter.ratePerSecond, DefaultRateLimitRPS)
	}
	if limiter.burst != DefaultRateLimitRPS {
		t.Fatalf("burst = %v, want %d", limiter.burst, DefaultRateLimitRPS)
	}
}

func TestTokenBucketLimiterConcurrentCheckAllowsOnlyBurst(t *testing.T) {
	clock := &fakeClock{now: time.Unix(1_700_000_000, 0)}
	limiter, err := NewTokenBucketLimiter(TokenBucketOptions{
		RatePerSecond: 1,
		Burst:         1,
		Clock:         clock,
	})
	if err != nil {
		t.Fatalf("NewTokenBucketLimiter() error = %v", err)
	}

	const callers = 64
	var allowed atomic.Int64
	var waitGroup sync.WaitGroup
	start := make(chan struct{})
	waitGroup.Add(callers)
	for range callers {
		go func() {
			defer waitGroup.Done()
			<-start
			if limiter.Allow("usr_concurrent").Allowed {
				allowed.Add(1)
			}
		}()
	}
	close(start)
	waitGroup.Wait()

	if got := allowed.Load(); got != 1 {
		t.Fatalf("allowed callers = %d, want 1", got)
	}
	if got := limiter.BucketCount(); got != 1 {
		t.Fatalf("bucket count = %d, want 1", got)
	}
}

func TestTokenBucketLimiterRefillsFromInjectedClock(t *testing.T) {
	clock := &fakeClock{now: time.Unix(1_700_000_000, 0)}
	limiter, err := NewTokenBucketLimiter(TokenBucketOptions{
		RatePerSecond: 2,
		Burst:         1,
		Clock:         clock,
	})
	if err != nil {
		t.Fatalf("NewTokenBucketLimiter() error = %v", err)
	}

	if decision := limiter.Allow("usr_refill"); !decision.Allowed {
		t.Fatal("first request was unexpectedly denied")
	}
	denied := limiter.Allow("usr_refill")
	if denied.Allowed {
		t.Fatal("second request was unexpectedly allowed")
	}
	if denied.RetryAfter != 500*time.Millisecond {
		t.Fatalf("retry after = %s, want 500ms", denied.RetryAfter)
	}

	clock.Advance(500 * time.Millisecond)
	if decision := limiter.Allow("usr_refill"); !decision.Allowed {
		t.Fatalf("request after refill was denied: %+v", decision)
	}
}

func TestTokenBucketLimiterCleanupRemovesOnlyIdlePrincipals(t *testing.T) {
	clock := &fakeClock{now: time.Unix(1_700_000_000, 0)}
	limiter, err := NewTokenBucketLimiter(TokenBucketOptions{
		RatePerSecond: 1,
		Burst:         2,
		IdleTTL:       time.Minute,
		Clock:         clock,
	})
	if err != nil {
		t.Fatalf("NewTokenBucketLimiter() error = %v", err)
	}

	limiter.Allow("usr_idle")
	clock.Advance(2 * time.Minute)
	limiter.Allow("usr_active")

	if removed := limiter.CleanupIdle(); removed != 1 {
		t.Fatalf("removed = %d, want 1", removed)
	}
	if got := limiter.BucketCount(); got != 1 {
		t.Fatalf("bucket count = %d, want 1", got)
	}
	if decision := limiter.Allow("usr_idle"); !decision.Allowed {
		t.Fatalf("cleaned principal was not recreated: %+v", decision)
	}
}

func TestTokenBucketLimiterRejectsNegativeOptions(t *testing.T) {
	if _, err := NewTokenBucketLimiter(TokenBucketOptions{RatePerSecond: -1}); err == nil {
		t.Fatal("negative rate was accepted")
	}
	if _, err := NewTokenBucketLimiter(TokenBucketOptions{Burst: -1}); err == nil {
		t.Fatal("negative burst was accepted")
	}
	if _, err := NewTokenBucketLimiter(TokenBucketOptions{IdleTTL: -time.Second}); err == nil {
		t.Fatal("negative idle TTL was accepted")
	}
}
