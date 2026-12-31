package mcp

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"math"
	"regexp"
	"strconv"
	"strings"
)

// MCP 协议版本与 2026-07-28 规范常量（无状态核心 + 扩展框架）。
const (
	ProtocolModern = "2026-07-28"
	ProtocolLegacy = "2025-06-18"

	HeaderProtocolVersion = "MCP-Protocol-Version"
	HeaderMethod          = "Mcp-Method"
	HeaderName            = "Mcp-Name"
	HeaderParamPrefix     = "Mcp-Param-"
	HeaderSessionID       = "Mcp-Session-Id"

	MetaProtocolVersion    = "io.modelcontextprotocol/protocolVersion"
	MetaClientInfo         = "io.modelcontextprotocol/clientInfo"
	MetaClientCapabilities = "io.modelcontextprotocol/clientCapabilities"
	MetaServerInfo         = "io.modelcontextprotocol/serverInfo"
	MetaSubscriptionID     = "io.modelcontextprotocol/subscriptionId"

	TasksExtension = "io.modelcontextprotocol/tasks"

	ResultTypeComplete      = "complete"
	ResultTypeInputRequired = "input_required"
	ResultTypeTask          = "task"

	ErrorCodeHeaderMismatch          = -32020
	ErrorCodeMissingClientCapability = -32021
	ErrorCodeUnsupportedProtocol     = -32022
	ErrorCodeMethodNotFound          = -32601
	headerBase64Prefix               = "=?base64?"
	headerBase64Suffix               = "?="
	legacyVersion20251125            = "2025-11-25"
	legacyVersion20250326            = "2025-03-26"
)

// legacyVersions 是网关兼容识别的会话式（initialize 握手）协议版本。
var legacyVersions = map[string]bool{
	ProtocolLegacy:        true,
	legacyVersion20251125: true,
	legacyVersion20250326: true,
}

// TraceContext 是 W3C Trace Context / Baggage 透传字段（_meta 的 traceparent/tracestate/baggage）。
type TraceContext struct {
	Traceparent string
	Tracestate  string
	Baggage     string
}

func (t TraceContext) Empty() bool {
	return t.Traceparent == "" && t.Tracestate == "" && t.Baggage == ""
}

type traceContextKey struct{}

func WithTraceContext(ctx context.Context, trace TraceContext) context.Context {
	return context.WithValue(ctx, traceContextKey{}, trace)
}

func TraceContextFrom(ctx context.Context) TraceContext {
	if ctx == nil {
		return TraceContext{}
	}
	if value, ok := ctx.Value(traceContextKey{}).(TraceContext); ok {
		return value
	}
	return TraceContext{}
}

// Implementation 是 clientInfo / serverInfo 的自报身份。
type Implementation struct {
	Name    string `json:"name"`
	Version string `json:"version,omitempty"`
}

// CacheMetadata 是 CacheableResult 的缓存提示（ttlMs 毫秒 + cacheScope public/private）。
type CacheMetadata struct {
	TTLMs      *int64 `json:"ttlMs,omitempty"`
	CacheScope string `json:"cacheScope,omitempty"`
}

// DiscoverResult 是 server/discover 的归一化结果。
type DiscoverResult struct {
	ResultType        string          `json:"resultType,omitempty"`
	SupportedVersions []string        `json:"supportedVersions"`
	Capabilities      json.RawMessage `json:"capabilities,omitempty"`
	ServerInfo        *Implementation `json:"serverInfo,omitempty"`
	Instructions      string          `json:"instructions,omitempty"`
	TTLMs             *int64          `json:"ttlMs,omitempty"`
	CacheScope        string          `json:"cacheScope,omitempty"`
}

type discoverWire struct {
	ResultType        string          `json:"resultType"`
	SupportedVersions []string        `json:"supportedVersions"`
	Capabilities      json.RawMessage `json:"capabilities"`
	Instructions      string          `json:"instructions"`
	Meta              struct {
		ServerInfo *Implementation `json:"io.modelcontextprotocol/serverInfo"`
	} `json:"_meta"`
	TTLMs      *int64 `json:"ttlMs"`
	CacheScope string `json:"cacheScope"`
}

func parseDiscoverResult(raw json.RawMessage) (DiscoverResult, error) {
	var wire discoverWire
	if err := json.Unmarshal(raw, &wire); err != nil {
		return DiscoverResult{}, fmt.Errorf("解析 server/discover 结果失败：%w", err)
	}
	result := DiscoverResult{
		ResultType:        wire.ResultType,
		SupportedVersions: wire.SupportedVersions,
		Capabilities:      wire.Capabilities,
		ServerInfo:        wire.Meta.ServerInfo,
		Instructions:      wire.Instructions,
		TTLMs:             wire.TTLMs,
		CacheScope:        wire.CacheScope,
	}
	if result.ResultType == "" {
		result.ResultType = ResultTypeComplete
	}
	return result, nil
}

// ToolsListChanged 判断 capabilities.tools.listChanged。
func (d DiscoverResult) ToolsListChanged() bool {
	if len(d.Capabilities) == 0 {
		return false
	}
	var caps struct {
		Tools struct {
			ListChanged bool `json:"listChanged"`
		} `json:"tools"`
	}
	if err := json.Unmarshal(d.Capabilities, &caps); err != nil {
		return false
	}
	return caps.Tools.ListChanged
}

// SupportsTasksExtension 判断 capabilities.extensions 是否声明 io.modelcontextprotocol/tasks。
func (d DiscoverResult) SupportsTasksExtension() bool {
	if len(d.Capabilities) == 0 {
		return false
	}
	var caps struct {
		Extensions map[string]json.RawMessage `json:"extensions"`
	}
	if err := json.Unmarshal(d.Capabilities, &caps); err != nil {
		return false
	}
	_, ok := caps.Extensions[TasksExtension]
	return ok
}

// ClientCapabilities 是 2026-07-28 每个请求 _meta 携带的客户端能力：
// elicitation / sampling（经 MRTR 转发到后端）与官方 tasks 扩展。
func ClientCapabilities() map[string]any {
	return map[string]any{
		"elicitation": map[string]any{"form": map[string]any{}},
		"sampling":    map[string]any{},
		"extensions": map[string]any{
			TasksExtension: map[string]any{},
		},
	}
}

// BuildRequestMeta 构造 2026-07-28 请求 _meta（协议版本、客户端身份与能力、OTel trace 上下文）。
func BuildRequestMeta(ctx context.Context, version string) map[string]any {
	meta := map[string]any{
		MetaProtocolVersion:    version,
		MetaClientInfo:         map[string]any{"name": clientName, "version": clientVersion},
		MetaClientCapabilities: ClientCapabilities(),
	}
	trace := TraceContextFrom(ctx)
	if trace.Traceparent != "" {
		meta["traceparent"] = trace.Traceparent
	}
	if trace.Tracestate != "" {
		meta["tracestate"] = trace.Tracestate
	}
	if trace.Baggage != "" {
		meta["baggage"] = trace.Baggage
	}
	return meta
}

// withRequestMeta 把 _meta 合并进 params（保留已有字段与其他 _meta 键）。
func withRequestMeta(params any, meta map[string]any) map[string]any {
	out := map[string]any{}
	switch value := params.(type) {
	case nil:
	case map[string]any:
		for key, item := range value {
			out[key] = item
		}
	default:
		if raw, err := json.Marshal(value); err == nil {
			var decoded map[string]any
			if json.Unmarshal(raw, &decoded) == nil {
				for key, item := range decoded {
					out[key] = item
				}
			}
		}
	}
	if existing, ok := out["_meta"].(map[string]any); ok {
		merged := make(map[string]any, len(existing)+len(meta))
		for key, value := range existing {
			merged[key] = value
		}
		for key, value := range meta {
			merged[key] = value
		}
		out["_meta"] = merged
		return out
	}
	out["_meta"] = meta
	return out
}

// EncodeHeaderValue 按 2026-07-28 Streamable HTTP 值编码规则编码 Mcp-Name / Mcp-Param-*：
// 非安全 ASCII、首尾空白或匹配 sentinel 模式的值使用 =?base64?...?= 编码。
func EncodeHeaderValue(value string) string {
	if headerValueSafe(value) {
		return value
	}
	return headerBase64Prefix + base64.StdEncoding.EncodeToString([]byte(value)) + headerBase64Suffix
}

// DecodeHeaderValue 解码 Mcp-Name / Mcp-Param-* 的 =?base64?...?= 值。
func DecodeHeaderValue(value string) string {
	if strings.HasPrefix(value, headerBase64Prefix) && strings.HasSuffix(value, headerBase64Suffix) {
		encoded := value[len(headerBase64Prefix) : len(value)-len(headerBase64Suffix)]
		if raw, err := base64.StdEncoding.DecodeString(encoded); err == nil {
			return string(raw)
		}
	}
	return value
}

func headerValueSafe(value string) bool {
	if value == "" {
		return false
	}
	if strings.HasPrefix(value, headerBase64Prefix) && strings.HasSuffix(value, headerBase64Suffix) {
		return false
	}
	if strings.Trim(value, " \t") != value {
		return false
	}
	for _, r := range value {
		if r == ' ' || r == '\t' {
			continue
		}
		if r < 0x21 || r > 0x7E {
			return false
		}
	}
	return true
}

var headerTokenPattern = regexp.MustCompile("^[!#$%&'*+\\-.^_`|~0-9A-Za-z]+$")

// xHeaderHint 是工具 inputSchema 中 x-mcp-header 注解的取值路径与目标头名称（Mcp-Param-{Name}）。
type xHeaderHint struct {
	Header string
	Path   []string
}

var xHeaderPrimitiveTypes = map[string]bool{"string": true, "integer": true, "boolean": true}

// parseToolHeaderHints 校验并提取 inputSchema 中的 x-mcp-header 注解；
// 违反 2026-07-28 约束（空/非法 token/重复/非原始类型/不在 properties-only 链上）时返回 ok=false，
// 调用方必须把该工具排除出 tools/list 结果。
func parseToolHeaderHints(schema json.RawMessage) ([]xHeaderHint, bool) {
	if len(schema) == 0 || string(schema) == "null" {
		return nil, true
	}
	var root any
	if err := json.Unmarshal(schema, &root); err != nil {
		return nil, true
	}
	if countKey(root, "x-mcp-header") == 0 {
		return nil, true
	}
	rootMap, ok := root.(map[string]any)
	if !ok {
		return nil, false
	}
	hints := make([]xHeaderHint, 0)
	seen := map[string]bool{}
	if !collectHeaderHints(rootMap, nil, seen, &hints) {
		return nil, false
	}
	if len(hints) != countKey(root, "x-mcp-header") {
		return nil, false
	}
	return hints, true
}

func collectHeaderHints(node map[string]any, path []string, seen map[string]bool, hints *[]xHeaderHint) bool {
	properties, ok := node["properties"].(map[string]any)
	if !ok {
		return true
	}
	for name, rawProp := range properties {
		prop, ok := rawProp.(map[string]any)
		if !ok {
			return false
		}
		propPath := append(append([]string{}, path...), name)
		if rawHeader, exists := prop["x-mcp-header"]; exists {
			header, ok := rawHeader.(string)
			if !ok || header == "" || !headerTokenPattern.MatchString(header) {
				return false
			}
			lower := strings.ToLower(header)
			if seen[lower] {
				return false
			}
			seen[lower] = true
			propType, _ := prop["type"].(string)
			if !xHeaderPrimitiveTypes[propType] {
				return false
			}
			*hints = append(*hints, xHeaderHint{Header: header, Path: propPath})
		}
		if !collectHeaderHints(prop, propPath, seen, hints) {
			return false
		}
	}
	return true
}

func countKey(value any, key string) int {
	switch node := value.(type) {
	case map[string]any:
		count := 0
		if _, ok := node[key]; ok {
			count++
		}
		for _, child := range node {
			count += countKey(child, key)
		}
		return count
	case []any:
		count := 0
		for _, child := range node {
			count += countKey(child, key)
		}
		return count
	default:
		return 0
	}
}

// extractXHeaderValues 按 x-mcp-header 路径从 arguments 中取值并编码为 Mcp-Param-{Name} 头。
func extractXHeaderValues(hints []xHeaderHint, arguments json.RawMessage) map[string]string {
	if len(hints) == 0 || len(arguments) == 0 {
		return nil
	}
	var args any
	if err := json.Unmarshal(arguments, &args); err != nil {
		return nil
	}
	out := map[string]string{}
	for _, hint := range hints {
		value, found := lookupPath(args, hint.Path)
		if !found || value == nil {
			continue
		}
		var text string
		switch typed := value.(type) {
		case string:
			text = typed
		case bool:
			text = strconv.FormatBool(typed)
		case float64:
			if math.Trunc(typed) == typed && math.Abs(typed) <= 9007199254740991 {
				text = strconv.FormatInt(int64(typed), 10)
			} else {
				text = strconv.FormatFloat(typed, 'f', -1, 64)
			}
		default:
			continue
		}
		out[HeaderParamPrefix+hint.Header] = EncodeHeaderValue(text)
	}
	return out
}

func lookupPath(value any, path []string) (any, bool) {
	current := value
	for _, key := range path {
		node, ok := current.(map[string]any)
		if !ok {
			return nil, false
		}
		next, ok := node[key]
		if !ok {
			return nil, false
		}
		current = next
	}
	return current, true
}

// chooseModernVersion 从 Server 声明支持的版本中选择网关可用的现代版本（当前仅实现 2026-07-28）。
func chooseModernVersion(versions []string) string {
	for _, version := range versions {
		if version == ProtocolModern {
			return ProtocolModern
		}
	}
	return ""
}

func hasLegacyVersion(versions []string) bool {
	for _, version := range versions {
		if legacyVersions[version] {
			return true
		}
	}
	return false
}

func pickLegacyVersion(versions []string) string {
	for _, preferred := range []string{ProtocolLegacy, legacyVersion20251125, legacyVersion20250326} {
		for _, version := range versions {
			if version == preferred {
				return preferred
			}
		}
	}
	return ProtocolLegacy
}

func parseSupportedVersions(data json.RawMessage) []string {
	if len(data) == 0 {
		return nil
	}
	var payload struct {
		Supported []string `json:"supported"`
	}
	if err := json.Unmarshal(data, &payload); err != nil {
		return nil
	}
	return payload.Supported
}

// isRecognizedModernError 判断 JSON-RPC 错误码是否属于 2026-07-28 规范保留区（-32020..-32099）。
func isRecognizedModernError(code int) bool {
	return code >= ErrorCodeHeaderMismatch && code <= -32001
}

// SubscriptionFilter 是 subscriptions/listen 的订阅过滤器（只订阅显式请求的通知类型）。
type SubscriptionFilter struct {
	ToolsListChanged      bool     `json:"toolsListChanged,omitempty"`
	PromptsListChanged    bool     `json:"promptsListChanged,omitempty"`
	ResourcesListChanged  bool     `json:"resourcesListChanged,omitempty"`
	ResourceSubscriptions []string `json:"resourceSubscriptions,omitempty"`
}

// NotificationHandler 处理 subscriptions/listen 流上的 server→client 通知。
type NotificationHandler func(method string, params json.RawMessage)
