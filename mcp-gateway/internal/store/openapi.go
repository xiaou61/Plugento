package store

import (
	"database/sql"
	"encoding/json"
	"errors"
	"strconv"
	"strings"
	"time"

	"github.com/redis/go-redis/v9"

	"github.com/xiaou61/plugento/mcp-gateway/internal/domain"
)

// OpenAPIConfig 是 OpenAPI 源 Server 的缓存配置：生效 baseUrl 与解析结果（operations 含白名单勾选状态）。
type OpenAPIConfig struct {
	BaseURL    string                    `json:"baseUrl"`
	Operations []domain.OpenAPIOperation `json:"operations"`
	UpdatedAt  time.Time                 `json:"updatedAt"`
}

const openapiSchema = `
CREATE TABLE IF NOT EXISTS mcp_openapi_servers (
  server_id INTEGER PRIMARY KEY REFERENCES mcp_servers(id) ON DELETE CASCADE,
  base_url TEXT NOT NULL DEFAULT '',
  operations_json TEXT NOT NULL DEFAULT '[]',
  updated_at TEXT NOT NULL
);
`

func (s *Store) GetOpenAPI(serverID int64) (OpenAPIConfig, error) {
	var baseURL, operationsJSON, updatedAt string
	err := s.db.QueryRow(`SELECT base_url, operations_json, updated_at FROM mcp_openapi_servers WHERE server_id = ?`,
		serverID).Scan(&baseURL, &operationsJSON, &updatedAt)
	if errors.Is(err, sql.ErrNoRows) {
		return OpenAPIConfig{Operations: []domain.OpenAPIOperation{}}, nil
	}
	if err != nil {
		return OpenAPIConfig{}, err
	}
	return OpenAPIConfig{
		BaseURL:    baseURL,
		Operations: decodeOpenAPIOperations(operationsJSON),
		UpdatedAt:  parseTime(updatedAt),
	}, nil
}

func (s *Store) SaveOpenAPI(serverID int64, cfg OpenAPIConfig) error {
	ops := cfg.Operations
	if ops == nil {
		ops = []domain.OpenAPIOperation{}
	}
	raw, err := json.Marshal(ops)
	if err != nil {
		return err
	}
	now := time.Now().UTC().Format(time.RFC3339Nano)
	_, err = s.db.Exec(`INSERT INTO mcp_openapi_servers (server_id, base_url, operations_json, updated_at)
		VALUES (?, ?, ?, ?)
		ON CONFLICT(server_id) DO UPDATE SET base_url = excluded.base_url,
			operations_json = excluded.operations_json, updated_at = excluded.updated_at`,
		serverID, strings.TrimSpace(cfg.BaseURL), string(raw), now)
	return err
}

func decodeOpenAPIOperations(text string) []domain.OpenAPIOperation {
	out := []domain.OpenAPIOperation{}
	if strings.TrimSpace(text) == "" {
		return out
	}
	_ = json.Unmarshal([]byte(text), &out)
	if out == nil {
		out = []domain.OpenAPIOperation{}
	}
	return out
}

func (s *RedisStore) openapiKey(serverID int64) string {
	return s.k("openapi:", strconv.FormatInt(serverID, 10))
}

func (s *RedisStore) GetOpenAPI(serverID int64) (OpenAPIConfig, error) {
	ctx, cancel := s.ctx()
	defer cancel()
	raw, err := s.rdb.Get(ctx, s.openapiKey(serverID)).Bytes()
	if errors.Is(err, redis.Nil) {
		return OpenAPIConfig{Operations: []domain.OpenAPIOperation{}}, nil
	}
	if err != nil {
		return OpenAPIConfig{}, err
	}
	var cfg OpenAPIConfig
	if err := json.Unmarshal(raw, &cfg); err != nil {
		return OpenAPIConfig{}, err
	}
	if cfg.Operations == nil {
		cfg.Operations = []domain.OpenAPIOperation{}
	}
	return cfg, nil
}

func (s *RedisStore) SaveOpenAPI(serverID int64, cfg OpenAPIConfig) error {
	ctx, cancel := s.ctx()
	defer cancel()
	if cfg.Operations == nil {
		cfg.Operations = []domain.OpenAPIOperation{}
	}
	raw, err := json.Marshal(cfg)
	if err != nil {
		return err
	}
	return s.rdb.Set(ctx, s.openapiKey(serverID), raw, 0).Err()
}
