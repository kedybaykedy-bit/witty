package wabridge

import (
	"context"
	"path/filepath"

	// mattn/go-sqlite3 is a cgo binding over the real SQLite C library. It is
	// the right choice here rather than a pure-Go port: Android 14+ seccomp
	// blocks the lstat syscall that the pure-Go libc shim uses, and SQLite
	// itself only needs open/fstatat/fsync.
	_ "github.com/mattn/go-sqlite3"

	"go.mau.fi/whatsmeow/store/sqlstore"
)

func openStore(storeDir string) (*sqlstore.Container, error) {
	path := filepath.Join(storeDir, "store.db")
	dsn := "file:" + path +
		"?_foreign_keys=on" +
		"&_journal_mode=WAL" +
		"&_synchronous=NORMAL" +
		"&_busy_timeout=10000"
	return sqlstore.New(context.Background(), "sqlite3", dsn, nil)
}
