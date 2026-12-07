package wrongbook

import (
	"crypto/rand"
	"fmt"
)

const maxIDSegment uint64 = 9999

// formatPublicID 将内部 user_id 与 wrong_book.id 格式化为 0012_0013，任一段超出 9999 返回 4098。
func formatPublicID(userID, itemID uint64) (string, error) {
	if userID > maxIDSegment || itemID > maxIDSegment {
		return "", ErrPublicIDRange
	}
	return fmt.Sprintf("%04d_%04d", userID, itemID), nil
}

// placeholderID 生成满足 chk_wrong_public_id 正则的随机临时占位标识，供自增插表后回填。
func placeholderID() (string, error) {
	var raw [8]byte
	if _, err := rand.Read(raw[:]); err != nil {
		return "", fmt.Errorf("generate wrong-book placeholder id: %w", err)
	}
	for i := range raw {
		raw[i] = '0' + raw[i]%10
	}
	return string(raw[:4]) + "_" + string(raw[4:]), nil
}

// validPublicID 校验 4+4 十进制分段格式（如 0012_0013）。
func validPublicID(val string) bool {
	if len(val) != 9 || val[4] != '_' {
		return false
	}
	for i, ch := range val {
		if i == 4 {
			continue
		}
		if ch < '0' || ch > '9' {
			return false
		}
	}
	return true
}
