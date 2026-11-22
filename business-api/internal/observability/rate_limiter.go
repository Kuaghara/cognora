package observability

import (
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"math"
	"strings"
	"sync"
	"time"
)

const (
	// DefaultRateLimitRPS is the shared.rate_limit_rps default used when no
	// explicit positive value is supplied.
	DefaultRateLimitRPS = 20
	// DefaultRateLimiterIdleTTL keeps inactive principals bounded without
	// disrupting short interactive bursts.
	DefaultRateLimiterIdleTTL = 10 * time.Minute
	maxRateLimitPrincipalLen  = 256
)

// RateLimitDecision describes the result of one token-bucket check.
type RateLimitDecision struct {
	Allowed    bool
	Remaining  int
	RetryAfter time.Duration
}

// RateLimiter is the minimal boundary consumed by HTTP middleware.
type RateLimiter interface {
	Allow(principal string) RateLimitDecision
}

// TokenBucketOptions configures TokenBucketLimiter. Zero values use defaults;
// negative values are rejected.
type TokenBucketOptions struct {
	RatePerSecond int
	Burst         int
	IdleTTL       time.Duration
	Clock         Clock
}

// TokenBucketLimiter is a concurrency-safe per-principal token bucket.
//
// The default capacity equals the configured one-second rate. This permits a
// short initial burst while enforcing sustained throughput per principal.
type TokenBucketLimiter struct {
	mu            sync.Mutex
	ratePerSecond float64
	burst         float64
	idleTTL       time.Duration
	clock         Clock
	buckets       map[string]*tokenBucket
}

type tokenBucket struct {
	tokens     float64
	lastRefill time.Time
	lastSeen   time.Time
}

// NewTokenBucketLimiter creates a limiter. A zero RatePerSecond uses
// DefaultRateLimitRPS; a zero Burst uses the effective per-second rate.
func NewTokenBucketLimiter(options TokenBucketOptions) (*TokenBucketLimiter, error) {
	rate := options.RatePerSecond
	if rate == 0 {
		rate = DefaultRateLimitRPS
	}
	if rate < 0 {
		return nil, errors.New("rate limit must not be negative")
	}

	burst := options.Burst
	if burst == 0 {
		burst = rate
	}
	if burst < 0 {
		return nil, errors.New("rate limit burst must not be negative")
	}

	idleTTL := options.IdleTTL
	if idleTTL == 0 {
		idleTTL = DefaultRateLimiterIdleTTL
	}
	if idleTTL < 0 {
		return nil, errors.New("rate limit idle TTL must not be negative")
	}

	clock := options.Clock
	if clock == nil {
		clock = SystemClock{}
	}

	return &TokenBucketLimiter{
		ratePerSecond: float64(rate),
		burst:         float64(burst),
		idleTTL:       idleTTL,
		clock:         clock,
		buckets:       make(map[string]*tokenBucket),
	}, nil
}

// NewDefaultTokenBucketLimiter returns a 20 rps limiter with a 20-request
// initial burst.
func NewDefaultTokenBucketLimiter() *TokenBucketLimiter {
	limiter, err := NewTokenBucketLimiter(TokenBucketOptions{})
	if err != nil {
		panic(err)
	}
	return limiter
}

// Allow consumes one token for a principal. Empty principals deliberately
// bypass this authenticated-user limiter and must be handled by a separate
// anonymous/IP policy.
func (l *TokenBucketLimiter) Allow(principal string) RateLimitDecision {
	key := rateLimitKey(principal)
	if key == "" {
		return RateLimitDecision{Allowed: true}
	}

	now := l.clock.Now()

	l.mu.Lock()
	defer l.mu.Unlock()

	bucket, exists := l.buckets[key]
	if !exists {
		bucket = &tokenBucket{
			tokens:     l.burst,
			lastRefill: now,
			lastSeen:   now,
		}
		l.buckets[key] = bucket
	} else {
		refillTokenBucket(bucket, now, l.ratePerSecond, l.burst)
		bucket.lastSeen = now
	}

	if bucket.tokens >= 1 {
		bucket.tokens--
		return RateLimitDecision{
			Allowed:   true,
			Remaining: int(math.Floor(bucket.tokens)),
		}
	}

	missing := 1 - bucket.tokens
	retryAfter := time.Duration(math.Ceil(missing / l.ratePerSecond * float64(time.Second)))
	if retryAfter <= 0 {
		retryAfter = time.Nanosecond
	}
	return RateLimitDecision{
		Allowed:    false,
		Remaining:  0,
		RetryAfter: retryAfter,
	}
}

// CleanupIdle removes principals that have not made a request within IdleTTL.
// It returns the number of removed buckets.
func (l *TokenBucketLimiter) CleanupIdle() int {
	now := l.clock.Now()

	l.mu.Lock()
	defer l.mu.Unlock()

	removed := 0
	for key, bucket := range l.buckets {
		elapsed := now.Sub(bucket.lastSeen)
		if elapsed >= l.idleTTL {
			delete(l.buckets, key)
			removed++
		}
	}
	return removed
}

// BucketCount reports the number of retained principals for lifecycle tests
// and operational checks.
func (l *TokenBucketLimiter) BucketCount() int {
	l.mu.Lock()
	defer l.mu.Unlock()
	return len(l.buckets)
}

func refillTokenBucket(bucket *tokenBucket, now time.Time, ratePerSecond, burst float64) {
	if !now.After(bucket.lastRefill) {
		return
	}
	elapsed := now.Sub(bucket.lastRefill).Seconds()
	bucket.tokens = math.Min(burst, bucket.tokens+elapsed*ratePerSecond)
	bucket.lastRefill = now
}

func rateLimitKey(principal string) string {
	principal = strings.TrimSpace(principal)
	if principal == "" {
		return ""
	}
	if len(principal) <= maxRateLimitPrincipalLen {
		return principal
	}
	sum := sha256.Sum256([]byte(principal))
	return "sha256:" + hex.EncodeToString(sum[:])
}
