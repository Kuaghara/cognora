package auth

import "testing"

func TestSecurePublicIdentifiersMatchDatabaseWidth(t *testing.T) {
	t.Parallel()

	publicID, err := (SecurePublicIDGenerator{}).NewPublicID()
	if err != nil {
		t.Fatalf("generate public ID: %v", err)
	}
	familyID, err := (SecureRefreshTokenGenerator{}).NewFamilyID()
	if err != nil {
		t.Fatalf("generate family ID: %v", err)
	}
	for name, value := range map[string]string{
		"public_id": publicID,
		"family_id": familyID,
	} {
		if len(value) != 26 {
			t.Fatalf("%s length = %d, want 26: %q", name, len(value), value)
		}
		for _, char := range value {
			if char > 0x7f {
				t.Fatalf("%s must be ASCII: %q", name, value)
			}
		}
	}
}
