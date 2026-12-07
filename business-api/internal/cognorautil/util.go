package cognorautil

import (
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"time"

	mysqldriver "github.com/go-sql-driver/mysql"
)

const (
	ulidAlphabet   = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
	mysqlDupErrNum = 1062
)

// Clock 抽象当前时间获取，便于单测注入确定性时钟。
type Clock interface {
	Now() time.Time
}

// RealClock 返回 UTC 当前时间。
type RealClock struct{}

// Now 返回当前 UTC 时间。
func (RealClock) Now() time.Time { return time.Now().UTC() }

// FixedClock 固定返回预设时间，供单元测试控制 TTL 与过期边界。
type FixedClock struct {
	Current time.Time
}

// Now 返回固定时间点。
func (c *FixedClock) Now() time.Time { return c.Current.UTC() }

// Advance 推进固定时钟。
func (c *FixedClock) Advance(d time.Duration) { c.Current = c.Current.Add(d) }

// NewULID 生成 26 位 Crockford Base32 ULID（与 CHAR(26) ascii_bin 列对齐）。
func NewULID(now time.Time) (string, error) {
	if now.IsZero() {
		now = time.Now().UTC()
	}
	ms := uint64(now.UTC().UnixMilli())
	var raw [16]byte
	raw[0] = byte(ms >> 40)
	raw[1] = byte(ms >> 32)
	raw[2] = byte(ms >> 24)
	raw[3] = byte(ms >> 16)
	raw[4] = byte(ms >> 8)
	raw[5] = byte(ms)
	if _, err := rand.Read(raw[6:]); err != nil {
		return "", fmt.Errorf("read random bytes: %w", err)
	}
	return encodeULID(raw), nil
}

// NewPublicID 生成对外暴露的 26 位 ULID 字符串。
func NewPublicID() string {
	id, err := NewULID(time.Now().UTC())
	if err != nil {
		panic(err)
	}
	return id
}

// NewPrefixedID 生成带业务前缀的唯一标识（如 req-... / run-... / conv-...）。
func NewPrefixedID(prefix string) string {
	id := NewPublicID()
	if prefix == "" {
		return id
	}
	return prefix + "-" + id
}

// SHA256Hex 计算字符串的 64 位小写十六进制 SHA-256 摘要。
func SHA256Hex(raw string) string {
	sum := sha256.Sum256([]byte(raw))
	return hex.EncodeToString(sum[:])
}

// IsDuplicateKey 判断错误是否为 MySQL 1062 唯一键冲突。
func IsDuplicateKey(err error) bool {
	if err == nil {
		return false
	}
	var mysqlErr *mysqldriver.MySQLError
	return errors.As(err, &mysqlErr) && mysqlErr.Number == mysqlDupErrNum
}

// Page 表示统一页码分页结果。
type Page[T any] struct {
	Items   []T   `json:"items"`
	Page    int   `json:"page"`
	Size    int   `json:"size"`
	Total   int64 `json:"total"`
	HasNext bool  `json:"hasNext"`
}

// CursorPage 表示统一游标分页结果。
type CursorPage[T any] struct {
	Items      []T     `json:"items"`
	HasNext    bool    `json:"hasNext"`
	NextCursor *string `json:"nextCursor"`
}

// NormalizePage 校验并收敛分页参数，返回 (page, size, offset)。
func NormalizePage(page, size, maxSize int) (int, int, int) {
	if maxSize <= 0 {
		maxSize = 100
	}
	if page < 1 {
		page = 1
	}
	if size < 1 {
		size = 20
	}
	if size > maxSize {
		size = maxSize
	}
	return page, size, (page - 1) * size
}

func encodeULID(b [16]byte) string {
	var out [26]byte
	out[0] = ulidAlphabet[(b[0]&224)>>5]
	out[1] = ulidAlphabet[b[0]&31]
	out[2] = ulidAlphabet[(b[1]&248)>>3]
	out[3] = ulidAlphabet[((b[1]&7)<<2)|((b[2]&192)>>6)]
	out[4] = ulidAlphabet[(b[2]&62)>>1]
	out[5] = ulidAlphabet[((b[2]&1)<<4)|((b[3]&240)>>4)]
	out[6] = ulidAlphabet[((b[3]&15)<<1)|((b[4]&128)>>7)]
	out[7] = ulidAlphabet[(b[4]&124)>>2]
	out[8] = ulidAlphabet[((b[4]&3)<<3)|((b[5]&224)>>5)]
	out[9] = ulidAlphabet[b[5]&31]
	out[10] = ulidAlphabet[(b[6]&248)>>3]
	out[11] = ulidAlphabet[((b[6]&7)<<2)|((b[7]&192)>>6)]
	out[12] = ulidAlphabet[(b[7]&62)>>1]
	out[13] = ulidAlphabet[((b[7]&1)<<4)|((b[8]&240)>>4)]
	out[14] = ulidAlphabet[((b[8]&15)<<1)|((b[9]&128)>>7)]
	out[15] = ulidAlphabet[(b[9]&124)>>2]
	out[16] = ulidAlphabet[((b[9]&3)<<3)|((b[10]&224)>>5)]
	out[17] = ulidAlphabet[b[10]&31]
	out[18] = ulidAlphabet[(b[11]&248)>>3]
	out[19] = ulidAlphabet[((b[11]&7)<<2)|((b[12]&192)>>6)]
	out[20] = ulidAlphabet[(b[12]&62)>>1]
	out[21] = ulidAlphabet[((b[12]&1)<<4)|((b[13]&240)>>4)]
	out[22] = ulidAlphabet[((b[13]&15)<<1)|((b[14]&128)>>7)]
	out[23] = ulidAlphabet[(b[14]&124)>>2]
	out[24] = ulidAlphabet[((b[14]&3)<<3)|((b[15]&224)>>5)]
	out[25] = ulidAlphabet[b[15]&31]
	return string(out[:])
}
