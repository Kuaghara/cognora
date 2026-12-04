// Package security 提供密码哈希、用户访问/刷新令牌、mTLS 证书加载与内部委托 JWT 鉴权。
package security

import (
	"errors"
	"fmt"

	"golang.org/x/crypto/bcrypt"
)

const (
	bcryptCost       = 10
	maxPasswordBytes = 72
)

// HashPassword 使用 BCrypt 计算密码哈希，拒绝空密码与超过 72 字节的输入。
func HashPassword(plain string) (string, error) {
	if plain == "" {
		return "", errors.New("password is required")
	}
	if len(plain) > maxPasswordBytes {
		return "", fmt.Errorf("password exceeds %d bytes", maxPasswordBytes)
	}
	raw, err := bcrypt.GenerateFromPassword([]byte(plain), bcryptCost)
	if err != nil {
		return "", fmt.Errorf("hash password: %w", err)
	}
	return string(raw), nil
}

// CheckPassword 恒定时间比对明文密码与 BCrypt 哈希。
func CheckPassword(hash, plain string) error {
	if hash == "" || plain == "" {
		return errors.New("password hash and plain password are required")
	}
	return bcrypt.CompareHashAndPassword([]byte(hash), []byte(plain))
}
