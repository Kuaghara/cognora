package auth

import (
	"context"
	"fmt"
	"sync"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/user"
)

var _ Repository = (*MemoryRepository)(nil)

// MemoryRepository is an in-memory Repository fake for service tests and local
// wiring. Its mutex models the row transaction/lock required by production
// implementations.
type MemoryRepository struct {
	mu sync.Mutex

	nextUserID       int64
	usersByID        map[int64]user.User
	userIDByPublicID map[string]int64
	userIDByUsername map[string]int64
	refreshTokens    map[string]RefreshTokenRecord
}

// NewMemoryRepository creates an empty repository.
func NewMemoryRepository() *MemoryRepository {
	return &MemoryRepository{
		usersByID:        make(map[int64]user.User),
		userIDByPublicID: make(map[string]int64),
		userIDByUsername: make(map[string]int64),
		refreshTokens:    make(map[string]RefreshTokenRecord),
	}
}

func (r *MemoryRepository) CreateUserWithRefreshToken(ctx context.Context, account user.User, refresh RefreshTokenRecord) (user.User, error) {
	if err := contextError(ctx); err != nil {
		return user.User{}, err
	}
	if refresh.TokenHash == "" || refresh.ID == "" {
		return user.User{}, ErrInvalidInput
	}

	r.mu.Lock()
	defer r.mu.Unlock()

	if account.PublicID == "" || account.Username == "" {
		return user.User{}, ErrInvalidInput
	}
	if _, exists := r.userIDByUsername[account.Username]; exists {
		return user.User{}, user.ErrUsernameConflict
	}
	if _, exists := r.userIDByPublicID[account.PublicID]; exists {
		return user.User{}, ErrInvalidInput
	}
	if _, exists := r.refreshTokens[refresh.TokenHash]; exists {
		return user.User{}, ErrInvalidInput
	}

	r.nextUserID++
	account.ID = r.nextUserID
	r.usersByID[account.ID] = account
	r.userIDByUsername[account.Username] = account.ID
	r.userIDByPublicID[account.PublicID] = account.ID

	refresh.UserID = account.ID
	r.refreshTokens[refresh.TokenHash] = cloneRefreshToken(refresh)
	return account, nil
}

func (r *MemoryRepository) FindUserByNormalizedUsername(ctx context.Context, username string) (user.User, error) {
	if err := contextError(ctx); err != nil {
		return user.User{}, err
	}
	r.mu.Lock()
	defer r.mu.Unlock()

	id, ok := r.userIDByUsername[username]
	if !ok {
		return user.User{}, user.ErrNotFound
	}
	return r.usersByID[id], nil
}

func (r *MemoryRepository) FindUserByPublicID(ctx context.Context, publicID string) (user.User, error) {
	if err := contextError(ctx); err != nil {
		return user.User{}, err
	}
	r.mu.Lock()
	defer r.mu.Unlock()

	id, ok := r.userIDByPublicID[publicID]
	if !ok {
		return user.User{}, user.ErrNotFound
	}
	return r.usersByID[id], nil
}

func (r *MemoryRepository) CreateRefreshToken(ctx context.Context, refresh RefreshTokenRecord) error {
	if err := contextError(ctx); err != nil {
		return err
	}
	r.mu.Lock()
	defer r.mu.Unlock()

	if _, ok := r.usersByID[refresh.UserID]; !ok {
		return user.ErrNotFound
	}
	if refresh.ID == "" || refresh.TokenHash == "" || refresh.FamilyID == "" || refresh.DeviceID == "" {
		return ErrInvalidInput
	}
	if _, exists := r.refreshTokens[refresh.TokenHash]; exists {
		return ErrInvalidInput
	}
	r.refreshTokens[refresh.TokenHash] = cloneRefreshToken(refresh)
	return nil
}

func (r *MemoryRepository) RotateRefreshToken(ctx context.Context, request RotateRefreshTokenRequest) (RotateRefreshTokenResult, error) {
	if err := contextError(ctx); err != nil {
		return RotateRefreshTokenResult{}, err
	}
	r.mu.Lock()
	defer r.mu.Unlock()

	current, ok := r.refreshTokens[request.CurrentTokenHash]
	if !ok {
		return RotateRefreshTokenResult{}, ErrInvalidRefreshToken
	}
	if current.DeviceID != request.DeviceID {
		return RotateRefreshTokenResult{}, ErrInvalidRefreshToken
	}
	if current.RotatedTo != nil {
		r.revokeFamilyLocked(current.FamilyID, request.Now)
		return RotateRefreshTokenResult{}, ErrRefreshReplay
	}
	if current.RevokedAt != nil || !request.Now.Before(current.ExpiresAt) {
		return RotateRefreshTokenResult{}, ErrInvalidRefreshToken
	}

	next := request.NextToken
	if next.ID == "" || next.TokenHash == "" || next.TokenHash == current.TokenHash {
		return RotateRefreshTokenResult{}, ErrInvalidInput
	}
	if _, exists := r.refreshTokens[next.TokenHash]; exists {
		return RotateRefreshTokenResult{}, ErrInvalidInput
	}
	if !next.ExpiresAt.After(request.Now) {
		return RotateRefreshTokenResult{}, ErrInvalidInput
	}
	account, ok := r.usersByID[current.UserID]
	if !ok {
		return RotateRefreshTokenResult{}, user.ErrNotFound
	}

	now := request.Now
	rotatedTo := next.ID
	current.RotatedTo = &rotatedTo
	current.LastUsedAt = timePointer(now)
	current.RevokedAt = timePointer(now)
	r.refreshTokens[current.TokenHash] = current

	next.UserID = current.UserID
	next.DeviceID = current.DeviceID
	next.FamilyID = current.FamilyID
	next.RotatedFrom = stringPointer(current.ID)
	if next.CreatedAt.IsZero() {
		next.CreatedAt = now
	}
	next.RevokedAt = nil
	next.LastUsedAt = nil
	r.refreshTokens[next.TokenHash] = cloneRefreshToken(next)

	return RotateRefreshTokenResult{User: account, FamilyID: current.FamilyID}, nil
}

func (r *MemoryRepository) RevokeRefreshFamily(ctx context.Context, userID int64, tokenHash, deviceID string, at time.Time) error {
	if err := contextError(ctx); err != nil {
		return err
	}
	if userID <= 0 {
		return ErrInvalidRefreshToken
	}
	r.mu.Lock()
	defer r.mu.Unlock()

	current, ok := r.refreshTokens[tokenHash]
	if !ok {
		return nil
	}
	if current.UserID != userID || current.DeviceID != deviceID {
		return ErrInvalidRefreshToken
	}
	r.revokeFamilyLocked(current.FamilyID, at)
	return nil
}

func (r *MemoryRepository) RevokeAllRefreshTokens(ctx context.Context, userID int64, at time.Time) error {
	if err := contextError(ctx); err != nil {
		return err
	}
	r.mu.Lock()
	defer r.mu.Unlock()

	if _, ok := r.usersByID[userID]; !ok {
		return user.ErrNotFound
	}
	for hash, token := range r.refreshTokens {
		if token.UserID == userID {
			r.revokeTokenLocked(hash, at)
		}
	}
	return nil
}

func (r *MemoryRepository) ApplyProfileUpdate(ctx context.Context, request ApplyProfileUpdateRequest) (user.User, error) {
	if err := contextError(ctx); err != nil {
		return user.User{}, err
	}
	r.mu.Lock()
	defer r.mu.Unlock()

	account, ok := r.usersByID[request.UserID]
	if !ok {
		return user.User{}, user.ErrNotFound
	}

	if request.Patch.Username != nil {
		canonical := *request.Patch.Username
		if canonical == "" {
			return user.User{}, ErrInvalidInput
		}
		if ownerID, exists := r.userIDByUsername[canonical]; exists && ownerID != account.ID {
			return user.User{}, user.ErrUsernameConflict
		}
		delete(r.userIDByUsername, account.Username)
		account.Username = canonical
		r.userIDByUsername[canonical] = account.ID
	}
	if request.Patch.DisplayName != nil {
		account.DisplayName = *request.Patch.DisplayName
	}
	if request.Patch.AvatarKey != nil {
		account.AvatarKey = *request.Patch.AvatarKey
	}
	if request.Patch.Grade != nil {
		account.Grade = *request.Patch.Grade
	}
	if request.PasswordHash != nil {
		account.PasswordHash = *request.PasswordHash
	}
	account.UpdatedAt = request.UpdatedAt
	r.usersByID[account.ID] = account

	if request.RevokeAllSessionsAt != nil {
		for hash, token := range r.refreshTokens {
			if token.UserID == account.ID {
				r.revokeTokenLocked(hash, *request.RevokeAllSessionsAt)
			}
		}
	}
	return account, nil
}

// RefreshTokenByHash returns a copy for tests and diagnostics.
func (r *MemoryRepository) RefreshTokenByHash(hash string) (RefreshTokenRecord, bool) {
	r.mu.Lock()
	defer r.mu.Unlock()
	token, ok := r.refreshTokens[hash]
	return cloneRefreshToken(token), ok
}

// RefreshTokensForUser returns copies ordered only for assertions.
func (r *MemoryRepository) RefreshTokensForUser(userID int64) []RefreshTokenRecord {
	r.mu.Lock()
	defer r.mu.Unlock()

	result := make([]RefreshTokenRecord, 0)
	for _, token := range r.refreshTokens {
		if token.UserID == userID {
			result = append(result, cloneRefreshToken(token))
		}
	}
	return result
}

func (r *MemoryRepository) revokeFamilyLocked(familyID string, at time.Time) {
	for hash, token := range r.refreshTokens {
		if token.FamilyID == familyID {
			r.revokeTokenLocked(hash, at)
		}
	}
}

func (r *MemoryRepository) revokeTokenLocked(hash string, at time.Time) {
	token := r.refreshTokens[hash]
	if token.RevokedAt == nil {
		token.RevokedAt = timePointer(at)
		r.refreshTokens[hash] = token
	}
}

func cloneRefreshToken(token RefreshTokenRecord) RefreshTokenRecord {
	token.RotatedFrom = cloneStringPointer(token.RotatedFrom)
	token.RotatedTo = cloneStringPointer(token.RotatedTo)
	token.LastUsedAt = cloneTimePointer(token.LastUsedAt)
	token.RevokedAt = cloneTimePointer(token.RevokedAt)
	return token
}

func stringPointer(value string) *string { return &value }

func timePointer(value time.Time) *time.Time { return &value }

func cloneStringPointer(value *string) *string {
	if value == nil {
		return nil
	}
	copyValue := *value
	return &copyValue
}

func cloneTimePointer(value *time.Time) *time.Time {
	if value == nil {
		return nil
	}
	copyValue := *value
	return &copyValue
}

func contextError(ctx context.Context) error {
	if ctx == nil {
		return fmt.Errorf("nil context")
	}
	return ctx.Err()
}
