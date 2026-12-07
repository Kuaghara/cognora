package database

import (
	"context"
	"database/sql"
	"errors"
	"fmt"

	"github.com/jmoiron/sqlx"
)

type txCtxKey struct{}

// DB 封装 *sqlx.DB 并通过 Context 实现单库跨包事务透传。
type DB struct {
	db *sqlx.DB
}

// New 用已有的 *sqlx.DB 构造事务透传封装（便于单测接入 sqlmock）。
func New(db *sqlx.DB) *DB {
	return &DB{db: db}
}

// SQLX 返回底层 *sqlx.DB，供迁移器与健康检查使用。
func (d *DB) SQLX() *sqlx.DB {
	return d.db
}

// Ping 检查数据库连通性。
func (d *DB) Ping(ctx context.Context) error {
	if d == nil || d.db == nil {
		return errors.New("database is nil")
	}
	return d.db.PingContext(ctx)
}

// Close 关闭数据库连接池。
func (d *DB) Close() error {
	if d == nil || d.db == nil {
		return nil
	}
	return d.db.Close()
}

// Conn 若 ctx 已在 InTx 事务内则返回当前 *sqlx.Tx，否则返回连接池 *sqlx.DB。
func (d *DB) Conn(ctx context.Context) sqlx.ExtContext {
	if tx := txFromContext(ctx); tx != nil {
		return tx
	}
	return d.db
}

// InTx 开启或复用单库本地事务：返回错误或发生 panic 时自动回滚，成功则提交。
func (d *DB) InTx(ctx context.Context, fn func(context.Context) error) error {
	return d.InTxWith(ctx, nil, fn)
}

// InTxWith 使用指定事务选项开启或复用单库本地事务。
func (d *DB) InTxWith(
	ctx context.Context,
	opts *sql.TxOptions,
	fn func(context.Context) error,
) error {
	if d == nil || d.db == nil {
		return errors.New("database is nil")
	}
	if fn == nil {
		return errors.New("transaction callback is required")
	}
	// 嵌套调用直接复用外层已开启的事务，确保跨包审批与计划写入共享同一提交边界。
	if txFromContext(ctx) != nil {
		return fn(ctx)
	}

	tx, err := d.db.BeginTxx(ctx, opts)
	if err != nil {
		return fmt.Errorf("begin tx: %w", err)
	}
	committed := false
	defer func() {
		if !committed {
			_ = tx.Rollback()
		}
	}()

	txCtx := context.WithValue(ctx, txCtxKey{}, tx)
	if err := fn(txCtx); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return fmt.Errorf("commit tx: %w", err)
	}
	committed = true
	return nil
}

func txFromContext(ctx context.Context) *sqlx.Tx {
	if ctx == nil {
		return nil
	}
	tx, _ := ctx.Value(txCtxKey{}).(*sqlx.Tx)
	return tx
}
