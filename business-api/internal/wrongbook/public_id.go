package wrongbook

import (
	"crypto/rand"
	"fmt"
	"strconv"
)

const wrongBookPublicIDSegmentMax = 9999

func newPublicID(userID, itemID uint64) (string, error) {
	if userID > wrongBookPublicIDSegmentMax || itemID > wrongBookPublicIDSegmentMax {
		return "", ErrPublicIDRange
	}
	return fmt.Sprintf(
		"%04s_%04s",
		reverseDigits(strconv.FormatUint(userID, 10)),
		reverseDigits(strconv.FormatUint(itemID, 10)),
	), nil
}

func newPublicIDPlaceholder() (string, error) {
	var value [8]byte
	if _, err := rand.Read(value[:]); err != nil {
		return "", fmt.Errorf("generate wrong-book public ID placeholder: %w", err)
	}
	for index := range value {
		value[index] = '0' + value[index]%10
	}
	return string(value[:4]) + "_" + string(value[4:]), nil
}

func validPublicID(value string) bool {
	if len(value) != 9 || value[4] != '_' {
		return false
	}
	for index, char := range value {
		if index == 4 {
			continue
		}
		if char < '0' || char > '9' {
			return false
		}
	}
	return true
}

func reverseDigits(value string) string {
	reversed := []byte(value)
	for left, right := 0, len(reversed)-1; left < right; left, right = left+1, right-1 {
		reversed[left], reversed[right] = reversed[right], reversed[left]
	}
	return string(reversed)
}
