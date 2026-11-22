package ai

import (
	"crypto/rand"
	"encoding/base32"
	"errors"
	"strings"
	"time"

	zhijianv1 "github.com/Kuaghara/complection/api/proto/gen/go/zhijian/v1"
)

var publicIDEncoding = base32.NewEncoding("0123456789ABCDEFGHJKMNPQRSTVWXYZ").WithPadding(base32.NoPadding)

// NewRunLease creates a short-lived internal execution capability.
//
// TLS client verification and delegated-JWT checks are transport concerns. The
// lease carries the ownership and fencing scope consumed by ai-service.
func NewRunLease(
	actorUserID string,
	spaceID string,
	conversationID string,
	allowedTools []string,
	ttl time.Duration,
) (*zhijianv1.RunLease, error) {
	if strings.TrimSpace(actorUserID) == "" || strings.TrimSpace(spaceID) == "" {
		return nil, errors.New("actor and space are required for a run lease")
	}
	if ttl <= 0 {
		return nil, errors.New("run lease TTL must be positive")
	}
	runID, err := randomLeaseID("run_")
	if err != nil {
		return nil, err
	}
	leaseID, err := randomLeaseID("lease_")
	if err != nil {
		return nil, err
	}
	return &zhijianv1.RunLease{
		RunId:           runID,
		LeaseId:         leaseID,
		LeaseGeneration: 1,
		UserId:          strings.TrimSpace(actorUserID),
		SpaceId:         strings.TrimSpace(spaceID),
		ConversationId:  strings.TrimSpace(conversationID),
		AllowedTools:    append([]string(nil), allowedTools...),
		ExpiresAtUnix:   time.Now().UTC().Add(ttl).Unix(),
	}, nil
}

func randomLeaseID(prefix string) (string, error) {
	var value [16]byte
	if _, err := rand.Read(value[:]); err != nil {
		return "", err
	}
	return prefix + publicIDEncoding.EncodeToString(value[:]), nil
}
