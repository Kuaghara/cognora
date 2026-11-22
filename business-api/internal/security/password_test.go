package security

import (
	"errors"
	"strconv"
	"testing"

	"golang.org/x/crypto/bcrypt"
)

func TestNewBcryptPasswordHasherRejectsInvalidCost(t *testing.T) {
	t.Parallel()

	for _, cost := range []int{bcrypt.MinCost - 1, bcrypt.MaxCost + 1} {
		cost := cost
		t.Run(strconv.Itoa(cost), func(t *testing.T) {
			_, err := NewBcryptPasswordHasher(cost)
			if !errors.Is(err, ErrInvalidBcryptCost) {
				t.Fatalf("expected ErrInvalidBcryptCost, got %v", err)
			}
		})
	}
}

func TestBcryptPasswordHasherHashAndVerify(t *testing.T) {
	t.Parallel()

	hasher, err := NewBcryptPasswordHasher(bcrypt.MinCost)
	if err != nil {
		t.Fatalf("create hasher: %v", err)
	}

	password := "correct horse battery staple"
	hash, err := hasher.HashPassword(password)
	if err != nil {
		t.Fatalf("hash password: %v", err)
	}
	if hash == password {
		t.Fatal("hash must not equal plaintext password")
	}
	if !hasher.VerifyPassword(password, hash) {
		t.Fatal("expected correct password to verify")
	}
	if hasher.VerifyPassword("wrong password", hash) {
		t.Fatal("expected incorrect password to fail")
	}
	if hasher.VerifyPassword(password, "not-a-bcrypt-hash") {
		t.Fatal("expected malformed hash to fail")
	}
}

func TestBcryptPasswordHasherUsesFreshSalt(t *testing.T) {
	t.Parallel()

	hasher, err := NewBcryptPasswordHasher(bcrypt.MinCost)
	if err != nil {
		t.Fatalf("create hasher: %v", err)
	}

	first, err := hasher.HashPassword("same-password")
	if err != nil {
		t.Fatalf("hash first password: %v", err)
	}
	second, err := hasher.HashPassword("same-password")
	if err != nil {
		t.Fatalf("hash second password: %v", err)
	}
	if first == second {
		t.Fatal("bcrypt hashes must use independent salts")
	}
}

func TestBcryptPasswordHasherRejectsBcryptLengthLimit(t *testing.T) {
	t.Parallel()

	hasher, err := NewBcryptPasswordHasher(bcrypt.MinCost)
	if err != nil {
		t.Fatalf("create hasher: %v", err)
	}

	password := make([]byte, 73)
	for i := range password {
		password[i] = 'a'
	}
	if _, err := hasher.HashPassword(string(password)); err == nil {
		t.Fatal("expected bcrypt to reject passwords longer than 72 bytes")
	}
}
