package store

import (
	"database/sql"
	"path/filepath"
	"testing"
	"time"

	"github.com/xiaou61/plugento/mcp-gateway/internal/domain"
)

// TestOpenMigratesLegacyServerColumns 验证旧库（无 source/trust_level 列）打开时自动补列且可读。
func TestOpenMigratesLegacyServerColumns(t *testing.T) {
	path := filepath.Join(t.TempDir(), "legacy.db")
	db, err := sql.Open("sqlite", path)
	if err != nil {
		t.Fatalf("open raw sqlite: %v", err)
	}
	if _, err := db.Exec(`CREATE TABLE mcp_servers (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  ref TEXT NOT NULL UNIQUE,
  name TEXT NOT NULL,
  transport TEXT NOT NULL DEFAULT 'http',
  url TEXT NOT NULL DEFAULT '',
  headers_json TEXT NOT NULL DEFAULT '{}',
  secret_headers_enc TEXT NOT NULL DEFAULT '',
  command_json TEXT NOT NULL DEFAULT '[]',
  cwd TEXT NOT NULL DEFAULT '',
  env_json TEXT NOT NULL DEFAULT '{}',
  secret_env_enc TEXT NOT NULL DEFAULT '',
  timeout_seconds INTEGER NOT NULL DEFAULT 60,
  enabled INTEGER NOT NULL DEFAULT 1,
  tools_json TEXT NOT NULL DEFAULT '[]',
  tools_fetched_at TEXT NULL,
  last_error TEXT NOT NULL DEFAULT '',
  last_checked_at TEXT NULL,
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL
)`); err != nil {
		t.Fatalf("create legacy schema: %v", err)
	}
	now := time.Now().UTC().Format(time.RFC3339Nano)
	if _, err := db.Exec(`INSERT INTO mcp_servers (ref, name, transport, url, created_at, updated_at) VALUES ('legacy', 'Legacy', 'http', 'https://example.com/mcp', ?, ?)`, now, now); err != nil {
		t.Fatalf("insert legacy row: %v", err)
	}
	_ = db.Close()

	st, err := Open(path)
	if err != nil {
		t.Fatalf("open store with legacy db: %v", err)
	}
	defer st.Close()
	legacy, err := st.GetServerByRef("legacy")
	if err != nil {
		t.Fatalf("read legacy server: %v", err)
	}
	if legacy.Source != "" || legacy.TrustLevel != "" {
		t.Fatalf("expected empty defaults for legacy row, got %+v", legacy)
	}
	created, err := st.CreateServer(domain.Server{
		Ref: "with-meta", Name: "With Meta", Transport: domain.TransportHTTP,
		URL: "https://example.com/mcp", Enabled: true, TimeoutSeconds: 60,
		Source: "registry", TrustLevel: "community", SourceName: "io.github.someone/with-meta", SourceVersion: "1.0.0",
	})
	if err != nil {
		t.Fatalf("create: %v", err)
	}
	if created.Source != "registry" || created.TrustLevel != "community" || created.SourceVersion != "1.0.0" {
		t.Fatalf("source metadata not persisted: %+v", created)
	}
	created.TrustLevel = "official"
	updated, err := st.UpdateServer(created)
	if err != nil {
		t.Fatalf("update: %v", err)
	}
	if updated.TrustLevel != "official" || updated.Source != "registry" {
		t.Fatalf("source metadata not updated: %+v", updated)
	}
}
