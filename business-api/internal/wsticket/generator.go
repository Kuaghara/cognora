package wsticket

import (
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"errors"
)

const secureTicketBytes = 32

// SecureTokenGenerator creates 256-bit opaque tickets and stores only their
// SHA-256 hashes. The raw ticket is returned exactly once by New.
type SecureTokenGenerator struct{}

// New creates a fresh URL-safe opaque ticket.
func (SecureTokenGenerator) New() (GeneratedTicket, error) {
	buffer := make([]byte, secureTicketBytes)
	if _, err := rand.Read(buffer); err != nil {
		return GeneratedTicket{}, err
	}
	raw := base64.RawURLEncoding.EncodeToString(buffer)
	hash := SecureTokenGenerator{}.Hash(raw)
	if raw == "" || hash == "" {
		return GeneratedTicket{}, errors.New("generated websocket ticket is empty")
	}
	return GeneratedTicket{Raw: raw, Hash: hash}, nil
}

// Hash returns the lowercase hexadecimal SHA-256 digest used by ws_tickets.
func (SecureTokenGenerator) Hash(raw string) string {
	sum := sha256.Sum256([]byte(raw))
	return hex.EncodeToString(sum[:])
}
