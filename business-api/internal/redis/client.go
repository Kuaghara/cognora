package redis

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"time"

	goredis "github.com/redis/go-redis/v9"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/config"
)

var _ Store = (*Client)(nil)

// 仅当持锁 token 匹配时才删除防重键，防止误删并发续约或后续新请求的锁。
var releaseDedupScript = goredis.NewScript(`
if redis.call("GET", KEYS[1]) == ARGV[1] then
	return redis.call("DEL", KEYS[1])
end
return 0
`)

// 原子自增并在首次命中时设置毫秒级过期时间，避免 INCR 与 EXPIRE 间崩溃造成永不过期键。
var rateLimitScript = goredis.NewScript(`
local current = redis.call("INCR", KEYS[1])
if current == 1 then
	redis.call("PEXPIRE", KEYS[1], ARGV[1])
end
return current
`)

// Client 封装 Go 专属持久化 Redis 连接并统一施加 cognora: 键前缀与 TTL。
type Client struct {
	rdb *goredis.Client
	cfg config.RedisConfig
}

// NewClient 通过 Redis URL 与场景配置建立客户端连接。
func NewClient(redisURL string, cfg config.RedisConfig) (*Client, error) {
	opts, err := goredis.ParseURL(redisURL)
	if err != nil {
		return nil, fmt.Errorf("parse redis url: %w", err)
	}
	return NewFromGoRedis(goredis.NewClient(opts), cfg), nil
}

// NewFromGoRedis 用外部 *goredis.Client 构造 Client（便于单测接入 miniredis）。
func NewFromGoRedis(rdb *goredis.Client, cfg config.RedisConfig) *Client {
	if cfg.KeyPrefix == "" {
		cfg.KeyPrefix = "cognora:"
	}
	return &Client{rdb: rdb, cfg: cfg}
}

// Ping 检测 Redis 连通性。
func (c *Client) Ping(ctx context.Context) error {
	return c.rdb.Ping(ctx).Err()
}

// Close 关闭底层 Redis 连接池。
func (c *Client) Close() error {
	if c == nil || c.rdb == nil {
		return nil
	}
	return c.rdb.Close()
}

func (c *Client) key(parts ...string) string {
	out := c.cfg.KeyPrefix
	for i, part := range parts {
		if i > 0 {
			out += ":"
		}
		out += part
	}
	return out
}

// IssueWSTicket 签发 60s 有效的一次性 WebSocket 票据。
func (c *Client) IssueWSTicket(ctx context.Context, hash string, payload WSTicket) error {
	raw, err := json.Marshal(payload)
	if err != nil {
		return fmt.Errorf("marshal ws ticket: %w", err)
	}
	return c.rdb.Set(ctx, c.key("ws_ticket", hash), raw, c.cfg.WSTicketTTL.Std()).Err()
}

// ConsumeWSTicket 使用原子 GETDEL 消费票据；不存在或过期返回 4012。
func (c *Client) ConsumeWSTicket(ctx context.Context, hash string) (WSTicket, error) {
	raw, err := c.rdb.GetDel(ctx, c.key("ws_ticket", hash)).Bytes()
	if errors.Is(err, goredis.Nil) {
		return WSTicket{}, apperr.ErrWSTicketInvalid
	}
	if err != nil {
		return WSTicket{}, fmt.Errorf("consume ws ticket: %w", err)
	}
	var out WSTicket
	if err := json.Unmarshal(raw, &out); err != nil {
		return WSTicket{}, fmt.Errorf("unmarshal ws ticket: %w", err)
	}
	return out, nil
}

// SetPhotoRef 写入 30 分钟拍照判题临时参考解。
func (c *Client) SetPhotoRef(ctx context.Context, sessionID string, ref PhotoRef) error {
	raw, err := json.Marshal(ref)
	if err != nil {
		return fmt.Errorf("marshal photo ref: %w", err)
	}
	return c.rdb.Set(ctx, c.key("photo_ref", sessionID), raw, c.cfg.PhotoReferenceTTL.Std()).Err()
}

// GetPhotoRef 读取拍照判题参考解；缺失或过期返回 4094。
func (c *Client) GetPhotoRef(ctx context.Context, sessionID string) (PhotoRef, error) {
	raw, err := c.rdb.Get(ctx, c.key("photo_ref", sessionID)).Bytes()
	if errors.Is(err, goredis.Nil) {
		return PhotoRef{}, apperr.ErrPhotoRefExpired
	}
	if err != nil {
		return PhotoRef{}, fmt.Errorf("get photo ref: %w", err)
	}
	var out PhotoRef
	if err := json.Unmarshal(raw, &out); err != nil {
		return PhotoRef{}, fmt.Errorf("unmarshal photo ref: %w", err)
	}
	return out, nil
}

// DelPhotoRef 在判题完成后立即删除临时参考解。
func (c *Client) DelPhotoRef(ctx context.Context, sessionID string) error {
	return c.rdb.Del(ctx, c.key("photo_ref", sessionID)).Err()
}

// AcquireDedup 通过 SET NX EX 抢占普通写接口防重锁，已存在时返回 false。
func (c *Client) AcquireDedup(ctx context.Context, userID, key, token string) (bool, error) {
	ok, err := c.rdb.SetNX(ctx, c.key("dedup", userID, key), token, c.cfg.DedupTTL.Std()).Result()
	if err != nil {
		return false, fmt.Errorf("acquire dedup: %w", err)
	}
	return ok, nil
}

// ReleaseDedup 通过 Lua 校验 token 一致后安全释放防重锁（业务失败回退用）。
func (c *Client) ReleaseDedup(ctx context.Context, userID, key, token string) (bool, error) {
	res, err := releaseDedupScript.Run(ctx, c.rdb, []string{c.key("dedup", userID, key)}, token).Int64()
	if err != nil {
		return false, fmt.Errorf("release dedup: %w", err)
	}
	return res == 1, nil
}

// GetConvCtx 读取活跃对话上下文热缓存。
func (c *Client) GetConvCtx(ctx context.Context, convID string) (ConvCtx, bool, error) {
	raw, err := c.rdb.Get(ctx, c.key("conv_ctx", convID)).Bytes()
	if errors.Is(err, goredis.Nil) {
		return ConvCtx{}, false, nil
	}
	if err != nil {
		return ConvCtx{}, false, fmt.Errorf("get conv ctx: %w", err)
	}
	var out ConvCtx
	if err := json.Unmarshal(raw, &out); err != nil {
		return ConvCtx{}, false, fmt.Errorf("unmarshal conv ctx: %w", err)
	}
	return out, true, nil
}

// SetConvCtx 更新活跃对话上下文热缓存。
func (c *Client) SetConvCtx(ctx context.Context, convID string, val ConvCtx) error {
	raw, err := json.Marshal(val)
	if err != nil {
		return fmt.Errorf("marshal conv ctx: %w", err)
	}
	return c.rdb.Set(ctx, c.key("conv_ctx", convID), raw, c.cfg.ConversationContextTTL.Std()).Err()
}

// DelConvCtx 失效活跃对话上下文热缓存。
func (c *Client) DelConvCtx(ctx context.Context, convID string) error {
	return c.rdb.Del(ctx, c.key("conv_ctx", convID)).Err()
}

// GetUserSpace 读取当前激活空间与助教人设热缓存。
func (c *Client) GetUserSpace(ctx context.Context, userID string) (UserSpaceCache, bool, error) {
	raw, err := c.rdb.Get(ctx, c.key("user_space", userID)).Bytes()
	if errors.Is(err, goredis.Nil) {
		return UserSpaceCache{}, false, nil
	}
	if err != nil {
		return UserSpaceCache{}, false, fmt.Errorf("get user space: %w", err)
	}
	var out UserSpaceCache
	if err := json.Unmarshal(raw, &out); err != nil {
		return UserSpaceCache{}, false, fmt.Errorf("unmarshal user space: %w", err)
	}
	return out, true, nil
}

// SetUserSpace 写入当前激活空间与助教人设热缓存。
func (c *Client) SetUserSpace(ctx context.Context, userID string, val UserSpaceCache) error {
	raw, err := json.Marshal(val)
	if err != nil {
		return fmt.Errorf("marshal user space: %w", err)
	}
	return c.rdb.Set(ctx, c.key("user_space", userID), raw, c.cfg.UserSpaceTTL.Std()).Err()
}

// DelUserSpace 在切空间或改人设时主动清除热缓存。
func (c *Client) DelUserSpace(ctx context.Context, userID string) error {
	return c.rdb.Del(ctx, c.key("user_space", userID)).Err()
}

// AllowRate 按窗口原子累加限流计数并判断是否仍在配额内。
func (c *Client) AllowRate(
	ctx context.Context,
	bucket RateBucket,
	userID string,
	winName string,
	limit int,
	window time.Duration,
) (bool, int64, error) {
	if !bucket.Valid() {
		return false, 0, apperr.Invalid("invalid rate limit bucket")
	}
	if limit <= 0 || window <= 0 {
		return false, 0, apperr.Invalid("rate limit and window must be positive")
	}
	k := c.key("rl", string(bucket), userID, winName)
	count, err := rateLimitScript.Run(ctx, c.rdb, []string{k}, window.Milliseconds()).Int64()
	if err != nil {
		return false, 0, fmt.Errorf("rate limit script: %w", err)
	}
	return count <= int64(limit), count, nil
}
