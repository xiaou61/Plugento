package mcp

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"strings"

	"github.com/xiaou61/plugento/mcp-gateway/internal/domain"
)

const (
	clientName    = "plugento-mcp-gateway"
	clientVersion = "0.2.0"
	maxToolsPages = 20
)

// CallResult 是一次 tools/call 归一化后的结果。
// ResultType 为空或 complete 表示普通结果；input_required 表示 MRTR 中间结果；
// task 表示 Tasks 扩展返回的任务句柄（Task 原始 JSON）。
type CallResult struct {
	Content           string
	StructuredContent json.RawMessage
	IsError           bool
	ResultType        string
	InputRequests     json.RawMessage
	RequestState      string
	Task              json.RawMessage
}

// TaskState 是 Tasks 扩展 tasks/get 返回的任务状态（完整任务对象）。
type TaskState struct {
	TaskID         string          `json:"taskId"`
	Status         string          `json:"status"`
	StatusMessage  string          `json:"statusMessage,omitempty"`
	CreatedAt      string          `json:"createdAt,omitempty"`
	LastUpdatedAt  string          `json:"lastUpdatedAt,omitempty"`
	TTLMs          *int64          `json:"ttlMs,omitempty"`
	PollIntervalMs *int64          `json:"pollIntervalMs,omitempty"`
	InputRequests  json.RawMessage `json:"inputRequests,omitempty"`
	Result         json.RawMessage `json:"result,omitempty"`
	Error          json.RawMessage `json:"error,omitempty"`
}

// Client 抽象传输层（stdio / Streamable HTTP），同一 Server 可缓存复用。
// 双栈：现代（2026-07-28 无状态 + _meta）与旧版（2025-06-18 initialize 握手）自动协商。
type Client interface {
	ListTools(ctx context.Context) ([]domain.Tool, error)
	CallTool(ctx context.Context, name string, arguments json.RawMessage) (CallResult, error)
	ContinueCall(ctx context.Context, name string, arguments json.RawMessage, inputResponses json.RawMessage, requestState string) (CallResult, error)
	GetTask(ctx context.Context, taskID string) (TaskState, error)
	UpdateTask(ctx context.Context, taskID string, inputResponses json.RawMessage) error
	CancelTask(ctx context.Context, taskID string) error
	Discover(ctx context.Context) (DiscoverResult, error)
	Listen(ctx context.Context, filter SubscriptionFilter, handler NotificationHandler) error
	ProtocolVersion() string
	ToolsCacheInfo() CacheMetadata
	ReadResource(ctx context.Context, uri string) (domain.ResourceContent, error)
	Close() error
	Closed() bool
	LastError() string
}

type rpcRequest struct {
	JSONRPC string `json:"jsonrpc"`
	ID      int64  `json:"id,omitempty"`
	Method  string `json:"method"`
	Params  any    `json:"params,omitempty"`
}

type rpcNotification struct {
	JSONRPC string `json:"jsonrpc"`
	Method  string `json:"method"`
	Params  any    `json:"params,omitempty"`
}

type rpcError struct {
	Code    int             `json:"code"`
	Message string          `json:"message"`
	Data    json.RawMessage `json:"data,omitempty"`
}

type rpcResponse struct {
	JSONRPC string          `json:"jsonrpc"`
	ID      json.RawMessage `json:"id,omitempty"`
	Method  string          `json:"method,omitempty"`
	Params  json.RawMessage `json:"params,omitempty"`
	Result  json.RawMessage `json:"result,omitempty"`
	Error   *rpcError       `json:"error,omitempty"`
}

func (r rpcResponse) err() error {
	if r.Error == nil {
		return nil
	}
	return fmt.Errorf("MCP 错误 %d：%s", r.Error.Code, r.Error.Message)
}

type listToolsResult struct {
	Tools      []rawTool `json:"tools"`
	NextCursor string    `json:"nextCursor"`
	TTLMs      *int64    `json:"ttlMs"`
	CacheScope string    `json:"cacheScope"`
}

type rawTool struct {
	Name        string          `json:"name"`
	Description string          `json:"description"`
	InputSchema json.RawMessage `json:"inputSchema"`
	Annotations struct {
		ReadOnlyHint    bool `json:"readOnlyHint"`
		DestructiveHint bool `json:"destructiveHint"`
	} `json:"annotations"`
	Meta struct {
		UI struct {
			ResourceURI string `json:"resourceUri"`
		} `json:"ui"`
	} `json:"_meta"`
}

func parseTools(raw json.RawMessage) ([]domain.Tool, string, error) {
	tools, next, _, _, err := parseToolsResult(raw)
	return tools, next, err
}

// parseToolsResult 解析 tools/list 并提取 CacheableResult（ttlMs/cacheScope）与 x-mcp-header 注解；
// 违反 x-mcp-header 约束的工具按规范排除。
func parseToolsResult(raw json.RawMessage) ([]domain.Tool, string, map[string][]xHeaderHint, CacheMetadata, error) {
	var result listToolsResult
	if err := json.Unmarshal(raw, &result); err != nil {
		return nil, "", nil, CacheMetadata{}, fmt.Errorf("解析 tools/list 结果失败：%w", err)
	}
	out := make([]domain.Tool, 0, len(result.Tools))
	hints := map[string][]xHeaderHint{}
	for _, tool := range result.Tools {
		if strings.TrimSpace(tool.Name) == "" {
			continue
		}
		toolHints, valid := parseToolHeaderHints(tool.InputSchema)
		if !valid {
			continue
		}
		if len(toolHints) > 0 {
			hints[tool.Name] = toolHints
		}
		schema := tool.InputSchema
		if len(schema) == 0 || string(schema) == "null" {
			schema = json.RawMessage(`{}`)
		}
		uiResourceURI := strings.TrimSpace(tool.Meta.UI.ResourceURI)
		if !strings.HasPrefix(uiResourceURI, "ui://") || len(uiResourceURI) > 400 {
			uiResourceURI = ""
		}
		out = append(out, domain.Tool{
			Name:          tool.Name,
			Description:   tool.Description,
			InputSchema:   schema,
			ReadOnly:      tool.Annotations.ReadOnlyHint,
			Destructive:   tool.Annotations.DestructiveHint,
			UIResourceUri: uiResourceURI,
		})
	}
	cache := CacheMetadata{TTLMs: result.TTLMs, CacheScope: result.CacheScope}
	return out, result.NextCursor, hints, cache, nil
}

type contentItem struct {
	Type string `json:"type"`
	Text string `json:"text"`
}

type rawCallToolResult struct {
	ResultType        string          `json:"resultType"`
	Content           []contentItem   `json:"content"`
	StructuredContent json.RawMessage `json:"structuredContent"`
	IsError           bool            `json:"isError"`
	InputRequests     json.RawMessage `json:"inputRequests"`
	RequestState      string          `json:"requestState"`
}

func parseCallResult(raw json.RawMessage) (CallResult, error) {
	return ParseCallResult(raw)
}

// ParseCallResult 解析 tools/call 结果（含 MRTR input_required 与 Tasks 扩展 task 句柄）。
func ParseCallResult(raw json.RawMessage) (CallResult, error) {
	var result rawCallToolResult
	if err := json.Unmarshal(raw, &result); err != nil {
		return CallResult{}, fmt.Errorf("解析 tools/call 结果失败：%w", err)
	}
	resultType := result.ResultType
	if resultType == "" {
		resultType = ResultTypeComplete
	}
	switch resultType {
	case ResultTypeComplete:
		parts := make([]string, 0, len(result.Content))
		for _, item := range result.Content {
			if item.Type == "text" && item.Text != "" {
				parts = append(parts, item.Text)
			}
		}
		structured := result.StructuredContent
		if len(structured) > 0 && string(structured) == "null" {
			structured = nil
		}
		return CallResult{
			Content:           strings.Join(parts, "\n"),
			StructuredContent: structured,
			IsError:           result.IsError,
			ResultType:        ResultTypeComplete,
		}, nil
	case ResultTypeInputRequired:
		return CallResult{
			ResultType:    ResultTypeInputRequired,
			InputRequests: result.InputRequests,
			RequestState:  result.RequestState,
		}, nil
	case ResultTypeTask:
		return CallResult{ResultType: ResultTypeTask, Task: raw}, nil
	default:
		return CallResult{}, fmt.Errorf("未知的 MCP resultType：%s", resultType)
	}
}

// ParseTaskState 解析 tasks/get 结果（resultType 为 complete 的 DetailedTask）。
func ParseTaskState(raw json.RawMessage) (TaskState, error) {
	var state TaskState
	if err := json.Unmarshal(raw, &state); err != nil {
		return TaskState{}, fmt.Errorf("解析 tasks/get 结果失败：%w", err)
	}
	return state, nil
}

func toolsCallParams(name string, arguments json.RawMessage) map[string]any {
	return toolsCallParamsWithInput(name, arguments, nil, "")
}

func toolsCallParamsWithInput(name string, arguments json.RawMessage, inputResponses json.RawMessage, requestState string) map[string]any {
	var args any = map[string]any{}
	if len(arguments) > 0 && strings.TrimSpace(string(arguments)) != "" && string(arguments) != "null" {
		var parsed any
		if err := json.Unmarshal(arguments, &parsed); err == nil {
			args = parsed
		}
	}
	params := map[string]any{"name": name, "arguments": args}
	if len(inputResponses) > 0 && strings.TrimSpace(string(inputResponses)) != "" && string(inputResponses) != "null" {
		var parsed any
		if err := json.Unmarshal(inputResponses, &parsed); err == nil {
			params["inputResponses"] = parsed
		}
	}
	if requestState != "" {
		params["requestState"] = requestState
	}
	return params
}

func tasksUpdateParams(taskID string, inputResponses json.RawMessage) map[string]any {
	params := map[string]any{"taskId": taskID, "inputResponses": map[string]any{}}
	if len(inputResponses) > 0 && strings.TrimSpace(string(inputResponses)) != "" && string(inputResponses) != "null" {
		var parsed any
		if err := json.Unmarshal(inputResponses, &parsed); err == nil {
			params["inputResponses"] = parsed
		}
	}
	return params
}

type rawResourceResult struct {
	Contents []struct {
		URI      string `json:"uri"`
		MimeType string `json:"mimeType"`
		Text     string `json:"text"`
		Blob     string `json:"blob"`
	} `json:"contents"`
}

// parseResourceContent 解析 resources/read 结果：取首个匹配 uri 的文本内容（blob 按 base64 解码）。
func parseResourceContent(raw json.RawMessage, wanted string) (domain.ResourceContent, error) {
	var result rawResourceResult
	if err := json.Unmarshal(raw, &result); err != nil {
		return domain.ResourceContent{}, fmt.Errorf("解析 resources/read 结果失败：%w", err)
	}
	for _, item := range result.Contents {
		if wanted != "" && item.URI != "" && item.URI != wanted {
			continue
		}
		text := item.Text
		if text == "" && item.Blob != "" {
			if decoded, err := base64.StdEncoding.DecodeString(item.Blob); err == nil {
				text = string(decoded)
			}
		}
		uri := item.URI
		if uri == "" {
			uri = wanted
		}
		return domain.ResourceContent{URI: uri, MimeType: item.MimeType, Text: text}, nil
	}
	return domain.ResourceContent{}, fmt.Errorf("MCP 资源无内容：%s", wanted)
}
