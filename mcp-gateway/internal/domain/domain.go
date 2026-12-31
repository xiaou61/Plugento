package domain

import (
	"encoding/json"
	"time"
)

const (
	TransportHTTP    = "http"
	TransportStdio   = "stdio"
	TransportOpenAPI = "openapi"
)

// Tool 是 MCP tools/list 归一化后的工具描述。
// UIResourceUri 来自工具 _meta.ui.resourceUri（MCP Apps 扩展，ADR-0101），非空表示带 ui:// 交互界面资源。
type Tool struct {
	Name          string          `json:"name"`
	Description   string          `json:"description"`
	InputSchema   json.RawMessage `json:"inputSchema,omitempty"`
	ReadOnly      bool            `json:"readOnly"`
	Destructive   bool            `json:"destructive"`
	UIResourceUri string          `json:"uiResourceUri,omitempty"`
}

// ResourceContent 是 MCP resources/read 归一化后的单个文本资源内容（MCP Apps 的 ui:// HTML）。
type ResourceContent struct {
	URI      string `json:"uri"`
	MimeType string `json:"mimeType"`
	Text     string `json:"text"`
}

// Server 是登记在网关中的 MCP Server（非敏感视图；secret 字段保存密文）。
type Server struct {
	ID               int64             `json:"id"`
	Ref              string            `json:"ref"`
	Name             string            `json:"name"`
	Transport        string            `json:"transport"`
	URL              string            `json:"url"`
	Headers          map[string]string `json:"headers"`
	Env              map[string]string `json:"env"`
	SecretHeadersEnc string            `json:"-"`
	SecretEnvEnc     string            `json:"-"`
	Command          []string          `json:"command"`
	Cwd              string            `json:"cwd"`
	TimeoutSeconds   int               `json:"timeoutSeconds"`
	Enabled          bool              `json:"enabled"`
	ProtocolVersion  string            `json:"protocolVersion"`
	CacheTTLMs       *int64            `json:"cacheTtlMs,omitempty"`
	CacheScope       string            `json:"cacheScope,omitempty"`
	// 来源与信任分级（ADR-0102，R2-7 工具投毒检测钩子）：source=manual/registry/server-card；trustLevel=official/community/local
	Source         string     `json:"source,omitempty"`
	TrustLevel     string     `json:"trustLevel,omitempty"`
	SourceName     string     `json:"sourceName,omitempty"`
	SourceVersion  string     `json:"sourceVersion,omitempty"`
	Tools          []Tool     `json:"tools"`
	ToolsFetchedAt *time.Time `json:"toolsFetchedAt"`
	LastError      string     `json:"lastError"`
	LastCheckedAt  *time.Time `json:"lastCheckedAt"`
	CreatedAt      time.Time  `json:"createdAt"`
	UpdatedAt      time.Time  `json:"updatedAt"`
}

// ServerInput 是管理端创建/更新 MCP Server 的请求。
// SecretHeaders / SecretEnv 为 nil 表示不修改已有密文；非 nil 时整体替换（空对象表示清空）。
type ServerInput struct {
	Ref            string            `json:"ref"`
	Name           string            `json:"name"`
	Transport      string            `json:"transport"`
	URL            string            `json:"url"`
	Headers        map[string]string `json:"headers"`
	SecretHeaders  map[string]string `json:"secretHeaders"`
	Command        []string          `json:"command"`
	Cwd            string            `json:"cwd"`
	Env            map[string]string `json:"env"`
	SecretEnv      map[string]string `json:"secretEnv"`
	TimeoutSeconds *int              `json:"timeoutSeconds"`
	Enabled        *bool             `json:"enabled"`
	BaseURL        *string           `json:"baseUrl"`
	Source         string            `json:"source"`
	TrustLevel     string            `json:"trustLevel"`
	SourceName     string            `json:"sourceName"`
	SourceVersion  string            `json:"sourceVersion"`
}

// OAuthConfig 是 MCP Server 的上游 OAuth/OBO 令牌配置（clientSecret 单独加密存储）。
type OAuthConfig struct {
	Flow        string `json:"flow"`
	TokenURL    string `json:"tokenUrl"`
	ClientID    string `json:"clientId"`
	Scope       string `json:"scope"`
	Audience    string `json:"audience"`
	UserIDParam string `json:"userIdParam"`
}

// CallLog 记录一次工具调用的元数据（不保存完整请求/响应正文）。
type CallLog struct {
	ID              string    `json:"id"`
	TS              time.Time `json:"ts"`
	WorkspaceID     int64     `json:"workspaceId"`
	RunID           string    `json:"runId"`
	SessionID       string    `json:"sessionId"`
	ToolCallID      string    `json:"toolCallId"`
	ServerRef       string    `json:"serverRef"`
	ServerName      string    `json:"serverName"`
	ToolName        string    `json:"toolName"`
	Status          string    `json:"status"`
	DurationMs      int64     `json:"durationMs"`
	ErrorMessage    string    `json:"errorMessage"`
	RequestSummary  string    `json:"requestSummary"`
	ResponseSummary string    `json:"responseSummary"`
	Artifacts       []string  `json:"artifacts"`
}
