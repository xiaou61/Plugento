package gateway

import (
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

// ADR-0090 T1：工具调用超时应明确告知结果未知，避免模型以同一参数重试造成重复副作用。
func TestToolCallTimeoutHint(t *testing.T) {
	mcpServer := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(r.Body)
		var req struct {
			ID     json.RawMessage `json:"id"`
			Method string          `json:"method"`
		}
		_ = json.Unmarshal(body, &req)
		switch req.Method {
		case "initialize":
			w.Header().Set("Mcp-Session-Id", "sess-timeout")
			w.Header().Set("Content-Type", "application/json")
			_ = json.NewEncoder(w).Encode(map[string]any{
				"jsonrpc": "2.0", "id": req.ID,
				"result": map[string]any{"protocolVersion": "2025-06-18", "capabilities": map[string]any{}},
			})
		case "notifications/initialized":
			w.WriteHeader(http.StatusAccepted)
		case "tools/list":
			w.Header().Set("Content-Type", "application/json")
			_ = json.NewEncoder(w).Encode(map[string]any{
				"jsonrpc": "2.0", "id": req.ID,
				"result": map[string]any{"tools": []map[string]any{{
					"name": "slow", "description": "slow tool",
					"inputSchema": map[string]any{"type": "object"},
				}}},
			})
		case "tools/call":
			time.Sleep(1500 * time.Millisecond)
			w.Header().Set("Content-Type", "text/event-stream")
			_, _ = fmt.Fprintf(w, "event: message\ndata: %s\n\n",
				fmt.Sprintf(`{"jsonrpc":"2.0","id":%s,"result":{"content":[{"type":"text","text":"late"}],"isError":false}}`, string(req.ID)))
		default:
			http.Error(w, "unknown method", http.StatusNotFound)
		}
	}))
	defer mcpServer.Close()

	env := newTestGateway(t, "")
	status, raw := env.request(t, http.MethodPost, "/admin/api/servers", "svc-token", map[string]any{
		"ref": "slow-http", "name": "慢工具服务", "transport": "http", "url": mcpServer.URL,
		"timeoutSeconds": 1,
	})
	if status != http.StatusOK {
		t.Fatalf("create slow server failed: %d %s", status, raw)
	}
	if status, raw := env.request(t, http.MethodPost, "/admin/api/servers/slow-http/refresh", "svc-token", map[string]any{}); status != http.StatusOK {
		t.Fatalf("refresh slow server failed: %d %s", status, raw)
	}
	status, raw = env.request(t, http.MethodPost, "/v1/mcp/tools/call", "svc-token", map[string]any{
		"workspaceId": 1, "serverRef": "slow-http", "tool": "slow", "arguments": map[string]any{},
	})
	if status != http.StatusOK {
		t.Fatalf("timeout call should still return 200 envelope, got %d %s", status, raw)
	}
	var resp callResponse
	if err := json.Unmarshal(raw, &resp); err != nil {
		t.Fatalf("decode call response: %v (%s)", err, raw)
	}
	if !resp.IsError || !strings.Contains(resp.Content, "结果未知") || !strings.Contains(resp.Content, "1s 超时") {
		t.Fatalf("expected timeout hint with unknown result, got %+v (%s)", resp, raw)
	}
}
