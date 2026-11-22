// Package migrations owns the embedded business_db SQL migrations.
package migrations

import "embed"

// Files contains every ordered, forward-only MySQL migration.
// SQL files live beside this file because go:embed cannot traverse parent directories.
//
//go:embed *.sql
var Files embed.FS
