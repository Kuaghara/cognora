package space

import "testing"

func TestRandomSpaceIDMatchesPublicIDSchema(t *testing.T) {
	id, err := randomSpaceID()
	if err != nil {
		t.Fatalf("randomSpaceID: %v", err)
	}
	if len(id) != 26 {
		t.Fatalf("ID length = %d, want 26: %q", len(id), id)
	}
	for _, char := range id {
		if char >= 'A' && char <= 'Z' {
			continue
		}
		if char >= '0' && char <= '9' {
			continue
		}
		t.Fatalf("ID contains unsupported character %q: %q", char, id)
	}
}
