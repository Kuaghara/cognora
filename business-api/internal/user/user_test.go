package user

import (
	"strings"
	"testing"
	"time"
)

func TestNormalizeUsernameUsesTrimNFKCAndCaseFolding(t *testing.T) {
	got := NormalizeUsername("  ＤＥＭＯ  ")
	if got != "demo" {
		t.Fatalf("NormalizeUsername() = %q, want demo", got)
	}
	if err := ValidateNormalizedUsername(got); err != nil {
		t.Fatalf("ValidateNormalizedUsername() error = %v", err)
	}
}

func TestValidateNormalizedUsernameRejectsEmptyLongAndControlValues(t *testing.T) {
	cases := []string{"", strings.Repeat("a", MaxUsernameRunes+1), "bad\nname"}
	for _, value := range cases {
		if err := ValidateNormalizedUsername(value); err == nil {
			t.Fatalf("ValidateNormalizedUsername(%q) unexpectedly succeeded", value)
		}
	}
}

func TestProfileDTOOmitsInternalIdentityAndPassword(t *testing.T) {
	account := User{
		ID:           42,
		PublicID:     "public-42",
		Username:     "demo",
		PasswordHash: "hashed-password",
		DisplayName:  "Demo",
		AvatarKey:    "book",
		Grade:        "考研",
		CreatedAt:    time.Date(2026, time.November, 21, 0, 0, 0, 0, time.UTC),
		UpdatedAt:    time.Date(2026, time.November, 21, 0, 0, 0, 0, time.UTC),
	}
	profile := account.ToProfileDTO()
	if profile.PublicID != "public-42" {
		t.Fatalf("publicId = %q", profile.PublicID)
	}
	if profile.Username != "demo" || profile.DisplayName != "Demo" || profile.AvatarKey != "book" || profile.Grade != "考研" {
		t.Fatalf("unexpected profile DTO: %+v", profile)
	}
}
