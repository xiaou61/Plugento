package gateway

import (
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

type modernStubCall struct {
	Method  string
	Headers http.Header
	Meta    map[string]any
	Params  map[string]any
}

type modernMCPStub struct {
	mu              sync.Mutex
	calls           []modernStubCall
	listCalls       int32
	notifyOnce      sync.Once
	listenConnected chan struct{}
	notifyCh        chan struct{}
}

func newModernMCPStub() *modernMCPStub {
	return &modernMCPStub{listenConnected: make(chan struct{}), notifyCh: make(chan struct{}, 1)}
}

func (s *modernMCPStub) record(method string, headers http.Header, params map[string]any) {
	meta, _ := params["_meta"].(map[string]any)
	s.mu.Lock()
	s.calls = append(s.calls, modernStubCall{Method: method, Headers: headers.Clone(), Meta: meta, Params: params})
	s.mu.Unlock()
}

func (s *modernMCPStub) lastCall(method string) (modernStubCall, bool) {
	s.mu.Lock()
	defer s.mu.Unlock()
	for i := len(s.calls) - 1; i >= 0; i-- {
		if s.calls[i].Method == method {
			return s.calls[i], true
		}
	}
	return modernStubCall{}, false
}

func writeStubResult(w http.ResponseWriter, id json.RawMessage, result map[string]any) {
	if _, ok := result["resultType"]; !ok {
		result["resultType"] = "complete"
	}
	w.Header().Set("Content-Type", "application/json")
	_ = json.NewEncoder(w).Encode(map[string]any{"jsonrpc": "2.0", "id": id, "result": result})
}

func (s *modernMCPStub) handler() http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		raw, _ := io.ReadAll(r.Body)
		var req struct {
			ID     json.RawMessage `json:"id"`
			Method string          `json:"method"`
			Params json.RawMessage `json:"params"`
		}
		if err := json.Unmarshal(raw, &req); err != nil {
			http.Error(w, "bad json", http.StatusBadRequest)
			return
		}
		params := map[string]any{}
		_ = json.Unmarshal(req.Params, &params)
		// 现代 Streamable HTTP 必须携带匹配的协议版本与 Mcp-Method 头
		if r.Header.Get("MCP-Protocol-Version") != "2026-07-28" {
			http.Error(w, "unsupported protocol", http.StatusBadRequest)
			return
		}
		if r.Header.Get("Mcp-Method") != req.Method {
			w.Header().Set("Content-Type", "application/json")
			w.WriteHeader(http.StatusBadRequest)
			_ = json.NewEncoder(w).Encode(map[string]any{"jsonrpc": "2.0", "id": req.ID,
				"error": map[string]any{"code": -32020, "message": "Mcp-Method header mismatch"}})
			return
		}
		s.record(req.Method, r.Header, params)
		switch req.Method {
		case "server/discover":
			writeStubResult(w, req.ID, map[string]any{
				"supportedVersions": []string{"2026-07-28"},
				"capabilities": map[string]any{
					"tools":      map[string]any{"listChanged": true},
					"extensions": map[string]any{"io.modelcontextprotocol/tasks": map[string]any{}},
				},
				"_meta": map[string]any{"io.modelcontextprotocol/serverInfo": map[string]any{
					"name": "modern-stub", "version": "1.0.0",
				}},
				"instructions": "modern stub",
				"ttlMs":        300000,
				"cacheScope":   "public",
			})
		case "tools/list":
			atomic.AddInt32(&s.listCalls, 1)
			writeStubResult(w, req.ID, map[string]any{
				"tools": []map[string]any{
					{
						"name": "echo", "description": "回显并回传协商上下文",
						"inputSchema": map[string]any{
							"type": "object",
							"properties": map[string]any{
								"text":   map[string]any{"type": "string"},
								"tenant": map[string]any{"type": "string", "x-mcp-header": "Tenant"},
							},
						},
						"annotations": map[string]any{"readOnlyHint": true},
					},
					{
						// 非法 x-mcp-header（number 类型不允许）：按规范必须排除出工具清单
						"name": "invalid_tool", "description": "非法注解工具",
						"inputSchema": map[string]any{
							"type": "object",
							"properties": map[string]any{
								"count": map[string]any{"type": "number", "x-mcp-header": "Count"},
							},
						},
					},
					{
						"name": "confirm", "description": "MRTR 确认",
						"inputSchema": map[string]any{"type": "object", "properties": map[string]any{}},
						"annotations": map[string]any{"readOnlyHint": false},
					},
					{
						"name": "long", "description": "返回任务句柄",
						"inputSchema": map[string]any{"type": "object", "properties": map[string]any{}},
						"annotations": map[string]any{"readOnlyHint": false},
					},
				},
				"ttlMs":      60000,
				"cacheScope": "public",
			})
		case "tools/call":
			name, _ := params["name"].(string)
			args, _ := params["arguments"].(map[string]any)
			if args == nil {
				args = map[string]any{}
			}
			meta, _ := params["_meta"].(map[string]any)
			switch name {
			case "echo":
				writeStubResult(w, req.ID, map[string]any{
					"content": []map[string]any{{"type": "text", "text": fmt.Sprint("echo:", args["text"])}},
					"structuredContent": map[string]any{
						"traceparent":        meta["traceparent"],
						"tracestate":         meta["tracestate"],
						"baggage":            meta["baggage"],
						"protocolVersion":    meta["io.modelcontextprotocol/protocolVersion"],
						"clientCapabilities": meta["io.modelcontextprotocol/clientCapabilities"],
						"tenantHeader":       r.Header.Get("Mcp-Param-Tenant"),
						"mcpName":            r.Header.Get("Mcp-Name"),
						"sessionHeader":      r.Header.Get("Mcp-Session-Id"),
					},
					"isError": false,
				})
			case "confirm":
				responses, _ := params["inputResponses"].(map[string]any)
				if responses == nil {
					writeStubResult(w, req.ID, map[string]any{
						"resultType": "input_required",
						"inputRequests": map[string]any{
							"confirm": map[string]any{
								"method": "elicitation/create",
								"params": map[string]any{"mode": "form", "message": "确认执行？"},
							},
						},
						"requestState": "st-1",
					})
					return
				}
				content := ""
				if item, ok := responses["confirm"].(map[string]any); ok {
					if inner, ok := item["content"].(map[string]any); ok {
						content = fmt.Sprint(inner["approved"])
					}
				}
				writeStubResult(w, req.ID, map[string]any{
					"content": []map[string]any{{"type": "text", "text": "confirmed:" + content}},
					"structuredContent": map[string]any{
						"requestState":   params["requestState"],
						"inputResponses": responses,
					},
					"isError": false,
				})
			case "long":
				writeStubResult(w, req.ID, map[string]any{
					"resultType":     "task",
					"taskId":         "task-1",
					"status":         "working",
					"createdAt":      time.Now().UTC().Format(time.RFC3339Nano),
					"lastUpdatedAt":  time.Now().UTC().Format(time.RFC3339Nano),
					"ttlMs":          600000,
					"pollIntervalMs": 100,
				})
			default:
				w.Header().Set("Content-Type", "application/json")
				_ = json.NewEncoder(w).Encode(map[string]any{"jsonrpc": "2.0", "id": req.ID,
					"error": map[string]any{"code": -32602, "message": "未知工具"}})
			}
		case "tasks/get":
			writeStubResult(w, req.ID, map[string]any{
				"taskId":        params["taskId"],
				"status":        "completed",
				"statusMessage": "已完成",
				"createdAt":     time.Now().UTC().Format(time.RFC3339Nano),
				"lastUpdatedAt": time.Now().UTC().Format(time.RFC3339Nano),
				"ttlMs":         600000,
				"result": map[string]any{
					"content":           []map[string]any{{"type": "text", "text": "task-done"}},
					"structuredContent": map[string]any{"taskId": params["taskId"], "ok": true},
					"isError":           false,
				},
			})
		case "tasks/update", "tasks/cancel":
			writeStubResult(w, req.ID, map[string]any{})
		case "subscriptions/listen":
			if r.Header.Get("Mcp-Method") != "subscriptions/listen" {
				http.Error(w, "bad method header", http.StatusBadRequest)
				return
			}
			flusher, _ := w.(http.Flusher)
			w.Header().Set("Content-Type", "text/event-stream")
			w.WriteHeader(http.StatusOK)
			ack := map[string]any{"jsonrpc": "2.0", "method": "notifications/subscriptions/acknowledged",
				"params": map[string]any{
					"_meta":         map[string]any{"io.modelcontextprotocol/subscriptionId": json.RawMessage(req.ID)},
					"notifications": map[string]any{"toolsListChanged": true},
				}}
			rawAck, _ := json.Marshal(ack)
			_, _ = fmt.Fprintf(w, "data: %s\n\n", rawAck)
			if flusher != nil {
				flusher.Flush()
			}
			s.notifyOnce.Do(func() { close(s.listenConnected) })
			select {
			case <-s.notifyCh:
				notification := map[string]any{"jsonrpc": "2.0", "method": "notifications/tools/list_changed",
					"params": map[string]any{"_meta": map[string]any{"io.modelcontextprotocol/subscriptionId": json.RawMessage(req.ID)}}}
				rawNote, _ := json.Marshal(notification)
				_, _ = fmt.Fprintf(w, "data: %s\n\n", rawNote)
				if flusher != nil {
					flusher.Flush()
				}
				<-r.Context().Done()
			case <-r.Context().Done():
			}
		default:
			w.Header().Set("Content-Type", "application/json")
			w.WriteHeader(http.StatusNotFound)
			_ = json.NewEncoder(w).Encode(map[string]any{"jsonrpc": "2.0", "id": req.ID,
				"error": map[string]any{"code": -32601, "message": "unknown method"}})
		}
	})
}

func TestModernMCPNegotiationCacheAndTrace(t *testing.T) {
	stub := newModernMCPStub()
	mcpServer := httptest.NewServer(stub.handler())
	t.Cleanup(mcpServer.Close)

	env := newTestGateway(t, "")
	status, raw := env.request(t, http.MethodPost, "/admin/api/servers", "svc-token", map[string]any{
		"ref": "modern", "name": "现代 MCP", "transport": "http", "url": mcpServer.URL,
	})
	if status != http.StatusOK {
		t.Fatalf("create failed: %d %s", status, raw)
	}
	status, raw = env.request(t, http.MethodPost, "/admin/api/servers/modern/refresh", "svc-token", map[string]any{})
	if status != http.StatusOK {
		t.Fatalf("refresh failed: %d %s", status, raw)
	}
	var view ServerView
	_ = json.Unmarshal(raw, &view)
	if view.ProtocolVersion != "2026-07-28" {
		t.Fatalf("expected negotiated 2026-07-28, got %q (%s)", view.ProtocolVersion, raw)
	}
	if view.CacheTTLMs == nil || *view.CacheTTLMs != 60000 || view.CacheScope != "public" {
		t.Fatalf("expected cache metadata ttlMs=60000 cacheScope=public, got %v %q", view.CacheTTLMs, view.CacheScope)
	}
	if view.ToolCount != 3 {
		t.Fatalf("invalid x-mcp-header tool should be excluded, got %d tools: %s", view.ToolCount, raw)
	}
	discoverCall, ok := stub.lastCall("server/discover")
	if !ok {
		t.Fatalf("server/discover not called during negotiation")
	}
	if discoverCall.Meta["io.modelcontextprotocol/protocolVersion"] != "2026-07-28" {
		t.Fatalf("discover request missing _meta protocolVersion: %+v", discoverCall.Meta)
	}
	if _, ok := discoverCall.Meta["io.modelcontextprotocol/clientCapabilities"]; !ok {
		t.Fatalf("discover request missing clientCapabilities: %+v", discoverCall.Meta)
	}

	// 数据面 tools/list 命中 CacheableResult ttlMs，不再访问上游
	status, raw = env.request(t, http.MethodPost, "/v1/mcp/tools/list", "svc-token", map[string]any{"serverRef": "modern"})
	if status != http.StatusOK {
		t.Fatalf("list failed: %d %s", status, raw)
	}
	var listResp listResponse
	_ = json.Unmarshal(raw, &listResp)
	if !listResp.Cached || listResp.ProtocolVersion != "2026-07-28" || listResp.CacheTTLMs == nil || *listResp.CacheTTLMs != 60000 {
		t.Fatalf("unexpected cached list response: %+v", listResp)
	}
	if got := atomic.LoadInt32(&stub.listCalls); got != 1 {
		t.Fatalf("expected cache hit (1 upstream tools/list), got %d", got)
	}

	// tools/call：现代请求头、_meta（含 OTel trace 与 tasks 扩展能力）、x-mcp-header 透传、无 Session-Id
	status, raw = env.request(t, http.MethodPost, "/v1/mcp/tools/call", "svc-token", map[string]any{
		"serverRef": "modern", "tool": "echo", "arguments": map[string]any{"text": "hi", "tenant": "acme"},
		"traceparent": "00-0af7651916cd43dd8448eb211c80319c-00f067aa0ba902b7-01",
		"tracestate":  "rojo=00f067aa0ba902b7",
		"baggage":     "userId=42",
	})
	if status != http.StatusOK {
		t.Fatalf("call failed: %d %s", status, raw)
	}
	var resp callResponse
	_ = json.Unmarshal(raw, &resp)
	if resp.IsError || resp.Content != "echo:hi" || resp.ResultType != "complete" || resp.ProtocolVersion != "2026-07-28" {
		t.Fatalf("unexpected call response: %+v (%s)", resp, raw)
	}
	var structured map[string]any
	_ = json.Unmarshal(resp.StructuredContent, &structured)
	if structured["traceparent"] != "00-0af7651916cd43dd8448eb211c80319c-00f067aa0ba902b7-01" ||
		structured["tracestate"] != "rojo=00f067aa0ba902b7" || structured["baggage"] != "userId=42" {
		t.Fatalf("trace context not propagated in _meta: %+v", structured)
	}
	if structured["protocolVersion"] != "2026-07-28" {
		t.Fatalf("protocolVersion missing in _meta: %+v", structured)
	}
	if structured["tenantHeader"] != "acme" {
		t.Fatalf("x-mcp-header Mcp-Param-Tenant not sent: %+v", structured)
	}
	if structured["mcpName"] != "echo" {
		t.Fatalf("Mcp-Name header not sent: %+v", structured)
	}
	if structured["sessionHeader"] != "" && structured["sessionHeader"] != nil {
		t.Fatalf("stateless 2026-07-28 request must not carry Mcp-Session-Id: %+v", structured)
	}
	capabilities, _ := structured["clientCapabilities"].(map[string]any)
	extensions, _ := capabilities["extensions"].(map[string]any)
	if _, ok := extensions["io.modelcontextprotocol/tasks"]; !ok {
		t.Fatalf("clientCapabilities must declare tasks extension: %+v", capabilities)
	}
	call, ok := stub.lastCall("tools/call")
	if !ok {
		t.Fatalf("tools/call not recorded")
	}
	if call.Headers.Get("Mcp-Method") != "tools/call" || call.Headers.Get("MCP-Protocol-Version") != "2026-07-28" {
		t.Fatalf("unexpected modern headers: %+v", call.Headers)
	}
	if traceparent := call.Headers.Get("traceparent"); traceparent != "00-0af7651916cd43dd8448eb211c80319c-00f067aa0ba902b7-01" {
		t.Fatalf("traceparent HTTP header not propagated: %q", traceparent)
	}

	// server/discover 数据面代理
	status, raw = env.request(t, http.MethodPost, "/v1/mcp/server/discover", "svc-token", map[string]any{"serverRef": "modern"})
	if status != http.StatusOK {
		t.Fatalf("discover failed: %d %s", status, raw)
	}
	var discover discoverResponse
	_ = json.Unmarshal(raw, &discover)
	if discover.ProtocolVersion != "2026-07-28" || len(discover.SupportedVersions) == 0 ||
		discover.ServerInfo == nil || discover.ServerInfo.Name != "modern-stub" {
		t.Fatalf("unexpected discover response: %+v (%s)", discover, raw)
	}
}

func TestModernMRTRInputRequiredRoundTrip(t *testing.T) {
	stub := newModernMCPStub()
	mcpServer := httptest.NewServer(stub.handler())
	t.Cleanup(mcpServer.Close)
	env := newTestGateway(t, "")
	if status, raw := env.request(t, http.MethodPost, "/admin/api/servers", "svc-token", map[string]any{
		"ref": "mtr", "name": "MRTR MCP", "transport": "http", "url": mcpServer.URL,
	}); status != http.StatusOK {
		t.Fatalf("create failed: %d %s", status, raw)
	}

	// 第一次：Server 返回 InputRequiredResult（elicitation），网关透传 inputRequests/requestState
	status, raw := env.request(t, http.MethodPost, "/v1/mcp/tools/call", "svc-token", map[string]any{
		"workspaceId": 1, "runId": "9", "toolCallId": "c1", "serverRef": "mtr", "tool": "confirm",
	})
	if status != http.StatusOK {
		t.Fatalf("call failed: %d %s", status, raw)
	}
	var resp callResponse
	_ = json.Unmarshal(raw, &resp)
	if resp.IsError || resp.ResultType != "input_required" || resp.RequestState != "st-1" {
		t.Fatalf("expected input_required result, got %+v (%s)", resp, raw)
	}
	var inputRequests map[string]map[string]any
	if err := json.Unmarshal(resp.InputRequests, &inputRequests); err != nil || inputRequests["confirm"]["method"] != "elicitation/create" {
		t.Fatalf("inputRequests not propagated: %s", resp.InputRequests)
	}
	_, callsRaw := env.request(t, http.MethodGet, "/admin/api/calls?page=1&size=10", "svc-token", nil)
	if !strings.Contains(string(callsRaw), `"status":"INPUT_REQUIRED"`) {
		t.Fatalf("call log should record INPUT_REQUIRED: %s", callsRaw)
	}

	// 第二次：携带 inputResponses + requestState 重试
	status, raw = env.request(t, http.MethodPost, "/v1/mcp/tools/call", "svc-token", map[string]any{
		"workspaceId": 1, "runId": "9", "toolCallId": "c1", "serverRef": "mtr", "tool": "confirm",
		"inputResponses": map[string]any{"confirm": map[string]any{
			"action": "accept", "content": map[string]any{"approved": true},
		}},
		"requestState": "st-1",
	})
	if status != http.StatusOK {
		t.Fatalf("continue call failed: %d %s", status, raw)
	}
	_ = json.Unmarshal(raw, &resp)
	if resp.IsError || resp.ResultType != "complete" || resp.Content != "confirmed:true" {
		t.Fatalf("unexpected continuation response: %+v (%s)", resp, raw)
	}
	call, _ := stub.lastCall("tools/call")
	if call.Params["requestState"] != "st-1" {
		t.Fatalf("requestState not echoed back: %+v", call.Params)
	}
	if _, ok := call.Params["inputResponses"]; !ok {
		t.Fatalf("inputResponses not forwarded: %+v", call.Params)
	}
}

func TestModernTasksExtensionProxy(t *testing.T) {
	stub := newModernMCPStub()
	mcpServer := httptest.NewServer(stub.handler())
	t.Cleanup(mcpServer.Close)
	env := newTestGateway(t, "")
	if status, raw := env.request(t, http.MethodPost, "/admin/api/servers", "svc-token", map[string]any{
		"ref": "tasks", "name": "Tasks MCP", "transport": "http", "url": mcpServer.URL,
	}); status != http.StatusOK {
		t.Fatalf("create failed: %d %s", status, raw)
	}
	status, raw := env.request(t, http.MethodPost, "/v1/mcp/tools/call", "svc-token", map[string]any{
		"workspaceId": 1, "runId": "11", "serverRef": "tasks", "tool": "long",
	})
	if status != http.StatusOK {
		t.Fatalf("task call failed: %d %s", status, raw)
	}
	var resp callResponse
	_ = json.Unmarshal(raw, &resp)
	if resp.ResultType != "task" || !strings.Contains(string(resp.Task), `"taskId":"task-1"`) {
		t.Fatalf("expected task handle, got %+v (%s)", resp, raw)
	}

	status, raw = env.request(t, http.MethodPost, "/v1/mcp/tasks/get", "svc-token", map[string]any{
		"workspaceId": 1, "serverRef": "tasks", "taskId": "task-1", "runId": "11", "tool": "long",
	})
	if status != http.StatusOK {
		t.Fatalf("tasks/get failed: %d %s", status, raw)
	}
	var task taskResponse
	_ = json.Unmarshal(raw, &task)
	if task.Status != "completed" || task.TaskID != "task-1" || task.Content != "task-done" ||
		!strings.Contains(string(task.StructuredContent), `"ok":true`) || task.ProtocolVersion != "2026-07-28" {
		t.Fatalf("unexpected task response: %+v (%s)", task, raw)
	}
	if status, raw = env.request(t, http.MethodPost, "/v1/mcp/tasks/update", "svc-token", map[string]any{
		"workspaceId": 1, "serverRef": "tasks", "taskId": "task-1",
		"inputResponses": map[string]any{"confirm": map[string]any{"action": "accept"}},
	}); status != http.StatusOK || !strings.Contains(string(raw), `"ok":true`) {
		t.Fatalf("tasks/update failed: %d %s", status, raw)
	}
	updateCall, ok := stub.lastCall("tasks/update")
	if !ok || updateCall.Params["taskId"] != "task-1" || updateCall.Params["inputResponses"] == nil {
		t.Fatalf("tasks/update params not forwarded: %+v", updateCall.Params)
	}
	if status, raw = env.request(t, http.MethodPost, "/v1/mcp/tasks/cancel", "svc-token", map[string]any{
		"workspaceId": 1, "serverRef": "tasks", "taskId": "task-1",
	}); status != http.StatusOK || !strings.Contains(string(raw), `"ok":true`) {
		t.Fatalf("tasks/cancel failed: %d %s", status, raw)
	}
	if _, ok := stub.lastCall("tasks/cancel"); !ok {
		t.Fatalf("tasks/cancel not forwarded")
	}
	if status, _ := env.request(t, http.MethodPost, "/v1/mcp/tasks/get", "svc-token", map[string]any{
		"serverRef": "tasks",
	}); status != http.StatusBadRequest {
		t.Fatalf("missing taskId expected 400, got %d", status)
	}
}

func TestModernSubscriptionsListenRefresh(t *testing.T) {
	stub := newModernMCPStub()
	mcpServer := httptest.NewServer(stub.handler())
	t.Cleanup(mcpServer.Close)
	env := newTestGateway(t, "")
	if status, raw := env.request(t, http.MethodPost, "/admin/api/servers", "svc-token", map[string]any{
		"ref": "sub", "name": "订阅 MCP", "transport": "http", "url": mcpServer.URL,
	}); status != http.StatusOK {
		t.Fatalf("create failed: %d %s", status, raw)
	}
	ch, cancel := env.gw.hub.Subscribe()
	defer cancel()
	if status, raw := env.request(t, http.MethodPost, "/admin/api/servers/sub/refresh", "svc-token", map[string]any{}); status != http.StatusOK {
		t.Fatalf("refresh failed: %d %s", status, raw)
	}
	select {
	case <-stub.listenConnected:
	case <-time.After(3 * time.Second):
		t.Fatalf("gateway did not open subscriptions/listen stream")
	}
	// 触发 tools/list_changed：网关广播 tools.changed 并刷新工具缓存
	stub.notifyCh <- struct{}{}
	deadline := time.After(3 * time.Second)
	gotChanged := false
	for !gotChanged {
		select {
		case payload := <-ch:
			if strings.Contains(string(payload), `"tools.changed"`) {
				gotChanged = true
			}
		case <-deadline:
			t.Fatalf("did not receive tools.changed event")
		}
	}
	refreshDeadline := time.After(3 * time.Second)
	for atomic.LoadInt32(&stub.listCalls) < 2 {
		select {
		case <-refreshDeadline:
			t.Fatalf("tools cache was not refreshed after list_changed notification (listCalls=%d)", atomic.LoadInt32(&stub.listCalls))
		case <-time.After(20 * time.Millisecond):
		}
	}
	listenCall, ok := stub.lastCall("subscriptions/listen")
	if !ok {
		t.Fatalf("subscriptions/listen not recorded")
	}
	filter, _ := listenCall.Params["notifications"].(map[string]any)
	if filter["toolsListChanged"] != true {
		t.Fatalf("listen filter should request toolsListChanged: %+v", listenCall.Params)
	}
}
