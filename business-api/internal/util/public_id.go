package util

import (
	"crypto/rand"
	"encoding/base32"
)

var publicIDEncoding = base32.NewEncoding("0123456789ABCDEFGHJKMNPQRSTVWXYZ").WithPadding(base32.NoPadding)

// NewPublicID returns a 26-character, URL-safe identifier that matches the
// CHAR(26) public_id columns in the business database.
func NewPublicID() (string, error) {
	var value [16]byte
	if _, err := rand.Read(value[:]); err != nil {
		return "", err
	}
	return publicIDEncoding.EncodeToString(value[:]), nil
}
