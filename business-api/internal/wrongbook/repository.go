package wrongbook

import "context"

type Repository interface {
	ResolveActiveSpaceID(ctx context.Context, actorUserID string) (string, error)
	AddOrIncrement(ctx context.Context, actorUserID, spaceID string, item Entry) (Entry, error)
	List(ctx context.Context, actorUserID, spaceID string, options ListOptions) ([]Entry, error)
	Get(ctx context.Context, actorUserID, spaceID, publicID string) (Entry, error)
	Update(ctx context.Context, actorUserID, spaceID string, item Entry) (Entry, error)
	SoftDelete(ctx context.Context, actorUserID, spaceID, publicID string) error
	CorrectQuestionBySource(
		ctx context.Context,
		actorUserID string,
		spaceID string,
		sourceRecordID string,
		correctedText string,
	) (bool, error)
	ListKnowledgeTags(ctx context.Context, actorUserID string) ([]KnowledgeTag, error)
	UpsertKnowledgeTag(ctx context.Context, actorUserID, tag string, wrongDelta int) error
}
