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
	clientName      = "plugento-mcp-gateway"
	clientVersion   = "0.1.0"
	protocolVersion = "2025-06-18"
	maxToolsPages   = 20
)

// CallResult 是一次 tools/call 归一化后的结果。
type CallResult struct {
	Content           string
	StructuredContent json.RawMessage
	IsError           bool
}

// Client 抽象传输层（stdio / Streamable HTTP），同一 Server 可缓存复用。
type Client interface {
	ListTools(ctx context.Context) ([]domain.Tool, error)
	CallTool(ctx context.Context, name string, arguments json.RawMessage) (CallResult, error)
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
	var result listToolsResult
	if err := json.Unmarshal(raw, &result); err != nil {
		return nil, "", fmt.Errorf("解析 tools/list 结果失败：%w", err)
	}
	out := make([]domain.Tool, 0, len(result.Tools))
	for _, tool := range result.Tools {
		if strings.TrimSpace(tool.Name) == "" {
			continue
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
	return out, result.NextCursor, nil
}

type rawCallResult struct {
	Content []struct {
		Type string `json:"type"`
		Text string `json:"text"`
	} `json:"content"`
	StructuredContent json.RawMessage `json:"structuredContent"`
	IsError           bool            `json:"isError"`
}

func parseCallResult(raw json.RawMessage) (CallResult, error) {
	var result rawCallResult
	if err := json.Unmarshal(raw, &result); err != nil {
		return CallResult{}, fmt.Errorf("解析 tools/call 结果失败：%w", err)
	}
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
	}, nil
}

func toolsCallParams(name string, arguments json.RawMessage) map[string]any {
	var args any = map[string]any{}
	if len(arguments) > 0 && strings.TrimSpace(string(arguments)) != "" && string(arguments) != "null" {
		var parsed any
		if err := json.Unmarshal(arguments, &parsed); err == nil {
			args = parsed
		}
	}
	return map[string]any{"name": name, "arguments": args}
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
