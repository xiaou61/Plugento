package mcp

import (
	"context"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
)

func TestHeaderValueEncoding(t *testing.T) {
	cases := map[string]string{
		"echo":         "echo",
		"us-west1":     "us-west1",
		"file:///a/b":  "file:///a/b",
		" padded ":     EncodeHeaderValue(" padded "),
		"中文名称":         EncodeHeaderValue("中文名称"),
		"=?base64?x?=": EncodeHeaderValue("=?base64?x?="),
	}
	for input, want := range cases {
		if got := EncodeHeaderValue(input); got != want {
			t.Fatalf("EncodeHeaderValue(%q) = %q, want %q", input, got, want)
		}
		if decoded := DecodeHeaderValue(want); decoded != input {
			t.Fatalf("DecodeHeaderValue(%q) = %q, want %q", want, decoded, input)
		}
	}
	if !strings.HasPrefix(EncodeHeaderValue("中文名称"), "=?base64?") {
		t.Fatalf("non-ASCII header value must be base64 sentinel encoded")
	}
	if !strings.HasPrefix(EncodeHeaderValue(" padded "), "=?base64?") {
		t.Fatalf("padded header value must be base64 sentinel encoded")
	}
}

func TestParseToolHeaderHints(t *testing.T) {
	valid := json.RawMessage(`{
		"type":"object",
		"properties":{
			"region":{"type":"string","x-mcp-header":"Region"},
			"nested":{"type":"object","properties":{"count":{"type":"integer","x-mcp-header":"Count"}}}
		}
	}`)
	hints, ok := parseToolHeaderHints(valid)
	if !ok || len(hints) != 2 {
		t.Fatalf("expected 2 valid hints, got %d ok=%v", len(hints), ok)
	}
	values := extractXHeaderValues(hints, json.RawMessage(`{"region":"us-west1","nested":{"count":42}}`))
	if values["Mcp-Param-Region"] != "us-west1" || values["Mcp-Param-Count"] != "42" {
		t.Fatalf("unexpected extracted headers: %+v", values)
	}
	// 值为 null 或缺失时不发头
	if got := extractXHeaderValues(hints, json.RawMessage(`{"region":null}`)); len(got) != 0 {
		t.Fatalf("null/missing values should omit headers: %+v", got)
	}

	invalidCases := []string{
		`{"type":"object","properties":{"n":{"type":"number","x-mcp-header":"N"}}}`,
		`{"type":"object","properties":{"a":{"type":"string","x-mcp-header":""}}}`,
		`{"type":"object","properties":{"a":{"type":"string","x-mcp-header":"Bad Header"}}}`,
		`{"type":"object","properties":{"a":{"type":"string","x-mcp-header":"X"},"b":{"type":"string","x-mcp-header":"x"}}}`,
		`{"type":"object","properties":{"list":{"type":"array","items":{"type":"object","properties":{"a":{"type":"string","x-mcp-header":"A"}}}}}}`,
		`{"type":"object","properties":{"a":{"type":"string","x-mcp-header":"A"}},"oneOf":[{"properties":{"b":{"type":"string","x-mcp-header":"B"}}}]}`,
	}
	for _, raw := range invalidCases {
		if _, ok := parseToolHeaderHints(json.RawMessage(raw)); ok {
			t.Fatalf("expected invalid x-mcp-header schema: %s", raw)
		}
	}
	if _, ok := parseToolHeaderHints(json.RawMessage(`{"type":"object","properties":{"text":{"type":"string"}}}`)); !ok {
		t.Fatalf("schema without x-mcp-header should be valid")
	}
}

func TestRequestMetaIncludesTraceAndCapabilities(t *testing.T) {
	ctx := WithTraceContext(context.Background(), TraceContext{
		Traceparent: "00-0af7651916cd43dd8448eb211c80319c-00f067aa0ba902b7-01",
		Tracestate:  "rojo=00f067aa0ba902b7",
		Baggage:     "userId=42",
	})
	meta := BuildRequestMeta(ctx, ProtocolModern)
	if meta[MetaProtocolVersion] != ProtocolModern || meta[MetaClientInfo] == nil || meta[MetaClientCapabilities] == nil {
		t.Fatalf("missing required meta fields: %+v", meta)
	}
	if meta["traceparent"] != "00-0af7651916cd43dd8448eb211c80319c-00f067aa0ba902b7-01" ||
		meta["tracestate"] != "rojo=00f067aa0ba902b7" || meta["baggage"] != "userId=42" {
		t.Fatalf("trace context missing in meta: %+v", meta)
	}
	merged := withRequestMeta(map[string]any{"name": "echo"}, meta)
	if merged["name"] != "echo" {
		t.Fatalf("withRequestMeta lost original params: %+v", merged)
	}
	if mergedMeta, ok := merged["_meta"].(map[string]any); !ok || mergedMeta[MetaProtocolVersion] != ProtocolModern {
		t.Fatalf("withRequestMeta missing _meta: %+v", merged)
	}
}

func TestParseCallResultTypes(t *testing.T) {
	complete, err := ParseCallResult(json.RawMessage(`{"content":[{"type":"text","text":"ok"}],"isError":false}`))
	if err != nil || complete.ResultType != ResultTypeComplete || complete.Content != "ok" {
		t.Fatalf("absent resultType must be treated as complete: %+v %v", complete, err)
	}
	inputRequired, err := ParseCallResult(json.RawMessage(`{"resultType":"input_required","inputRequests":{"k":{"method":"elicitation/create"}},"requestState":"st"}`))
	if err != nil || inputRequired.ResultType != ResultTypeInputRequired || inputRequired.RequestState != "st" || len(inputRequired.InputRequests) == 0 {
		t.Fatalf("unexpected input_required parse: %+v %v", inputRequired, err)
	}
	task, err := ParseCallResult(json.RawMessage(`{"resultType":"task","taskId":"t1","status":"working","ttlMs":1000}`))
	if err != nil || task.ResultType != ResultTypeTask || !strings.Contains(string(task.Task), `"taskId":"t1"`) {
		t.Fatalf("unexpected task parse: %+v %v", task, err)
	}
	if _, err := ParseCallResult(json.RawMessage(`{"resultType":"unknown_ext"}`)); err == nil {
		t.Fatalf("unknown resultType must be rejected")
	}
}

type fakeModernServer struct {
	mu            sync.Mutex
	methods       []string
	metaReceived  []map[string]any
	headers       []http.Header
	supportedList []string
	legacyOnly    bool
	plain404      bool
}

func (f *fakeModernServer) handler() http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		raw, _ := io.ReadAll(r.Body)
		var req struct {
			ID     json.RawMessage `json:"id"`
			Method string          `json:"method"`
			Params json.RawMessage `json:"params"`
		}
		_ = json.Unmarshal(raw, &req)
		params := map[string]any{}
		_ = json.Unmarshal(req.Params, &params)
		meta, _ := params["_meta"].(map[string]any)
		f.mu.Lock()
		f.methods = append(f.methods, req.Method)
		f.metaReceived = append(f.metaReceived, meta)
		f.headers = append(f.headers, r.Header.Clone())
		f.mu.Unlock()
		writeResult := func(result map[string]any) {
			w.Header().Set("Content-Type", "application/json")
			_ = json.NewEncoder(w).Encode(map[string]any{"jsonrpc": "2.0", "id": req.ID, "result": result})
		}
		writeError := func(status, code int, message string, data any) {
			w.Header().Set("Content-Type", "application/json")
			w.WriteHeader(status)
			errObj := map[string]any{"code": code, "message": message}
			if data != nil {
				errObj["data"] = data
			}
			_ = json.NewEncoder(w).Encode(map[string]any{"jsonrpc": "2.0", "id": req.ID, "error": errObj})
		}
		if f.plain404 && req.Method == "server/discover" {
			http.NotFound(w, r)
			return
		}
		if f.legacyOnly {
			switch req.Method {
			case "initialize":
				writeResult(map[string]any{"protocolVersion": "2025-06-18", "capabilities": map[string]any{}})
			case "notifications/initialized":
				w.WriteHeader(http.StatusAccepted)
			case "tools/list":
				writeResult(map[string]any{"tools": []map[string]any{{"name": "legacy_tool", "inputSchema": map[string]any{"type": "object"}}}})
			default:
				writeError(http.StatusOK, -32601, "unknown method", nil)
			}
			return
		}
		if req.Method == "server/discover" {
			code, _ := meta[MetaProtocolVersion].(string)
			if code != ProtocolModern {
				supported := f.supportedList
				if len(supported) == 0 {
					supported = []string{"1900-01-01"}
				}
				writeError(http.StatusBadRequest, ErrorCodeUnsupportedProtocol, "Unsupported protocol version",
					map[string]any{"supported": supported, "requested": code})
				return
			}
			writeResult(map[string]any{
				"resultType": "complete", "supportedVersions": []string{ProtocolModern},
				"capabilities": map[string]any{"tools": map[string]any{"listChanged": false}},
				"ttlMs":        5000, "cacheScope": "private",
			})
			return
		}
		if r.Header.Get(HeaderProtocolVersion) != ProtocolModern || r.Header.Get(HeaderMethod) != req.Method {
			writeError(http.StatusBadRequest, ErrorCodeHeaderMismatch, "header mismatch", nil)
			return
		}
		switch req.Method {
		case "tools/list":
			writeResult(map[string]any{
				"tools": []map[string]any{{"name": "ping", "inputSchema": map[string]any{"type": "object"}}},
				"ttlMs": 12000, "cacheScope": "public",
			})
		case "tools/call":
			responses, _ := params["inputResponses"].(map[string]any)
			if responses == nil {
				writeResult(map[string]any{
					"resultType":    "input_required",
					"inputRequests": map[string]any{"confirm": map[string]any{"method": "elicitation/create"}},
					"requestState":  "opaque-1",
				})
				return
			}
			writeResult(map[string]any{
				"resultType": "complete",
				"content":    []map[string]any{{"type": "text", "text": "done"}},
				"structuredContent": map[string]any{
					"requestState": params["requestState"],
					"name":         r.Header.Get(HeaderName),
				},
			})
		case "tasks/get":
			writeResult(map[string]any{
				"resultType": "complete", "taskId": params["taskId"], "status": "working",
				"createdAt": "2026-01-01T00:00:00Z", "lastUpdatedAt": "2026-01-01T00:00:00Z", "ttlMs": 60000, "pollIntervalMs": 50,
			})
		case "tasks/update", "tasks/cancel":
			writeResult(map[string]any{"resultType": "complete"})
		default:
			writeError(http.StatusNotFound, -32601, "unknown method", nil)
		}
	})
}

func TestHTTPClientModernFlow(t *testing.T) {
	fake := &fakeModernServer{}
	ts := httptest.NewServer(fake.handler())
	defer ts.Close()
	client := NewHTTPClient(ts.URL, nil, nil)
	ctx := WithTraceContext(context.Background(), TraceContext{Traceparent: "00-0af7651916cd43dd8448eb211c80319c-00f067aa0ba902b7-01"})

	tools, err := client.ListTools(ctx)
	if err != nil || len(tools) != 1 || tools[0].Name != "ping" {
		t.Fatalf("ListTools failed: %+v %v", tools, err)
	}
	if client.ProtocolVersion() != ProtocolModern {
		t.Fatalf("expected negotiated modern version, got %q", client.ProtocolVersion())
	}
	cache := client.ToolsCacheInfo()
	if cache.TTLMs == nil || *cache.TTLMs != 12000 || cache.CacheScope != "public" {
		t.Fatalf("cache metadata not parsed: %+v", cache)
	}

	result, err := client.CallTool(ctx, "confirm", json.RawMessage(`{}`))
	if err != nil || result.ResultType != ResultTypeInputRequired || result.RequestState != "opaque-1" {
		t.Fatalf("expected input_required, got %+v %v", result, err)
	}
	continued, err := client.ContinueCall(ctx, "confirm", json.RawMessage(`{}`),
		json.RawMessage(`{"confirm":{"action":"accept"}}`), "opaque-1")
	if err != nil || continued.ResultType != ResultTypeComplete || continued.Content != "done" {
		t.Fatalf("ContinueCall failed: %+v %v", continued, err)
	}

	task, err := client.GetTask(ctx, "t-1")
	if err != nil || task.TaskID != "t-1" || task.Status != "working" || task.PollIntervalMs == nil || *task.PollIntervalMs != 50 {
		t.Fatalf("GetTask failed: %+v %v", task, err)
	}
	if err := client.UpdateTask(ctx, "t-1", json.RawMessage(`{"confirm":{"action":"accept"}}`)); err != nil {
		t.Fatalf("UpdateTask failed: %v", err)
	}
	if err := client.CancelTask(ctx, "t-1"); err != nil {
		t.Fatalf("CancelTask failed: %v", err)
	}

	discover, err := client.Discover(ctx)
	if err != nil || len(discover.SupportedVersions) == 0 || discover.SupportedVersions[0] != ProtocolModern {
		t.Fatalf("Discover failed: %+v %v", discover, err)
	}
	fake.mu.Lock()
	defer fake.mu.Unlock()
	for i, header := range fake.headers {
		if header.Get(HeaderSessionID) != "" {
			t.Fatalf("modern request #%d (%s) must not carry Mcp-Session-Id", i, fake.methods[i])
		}
	}
	for _, method := range fake.methods {
		if method == "initialize" || method == "notifications/initialized" {
			t.Fatalf("modern flow must not perform legacy handshake: %v", fake.methods)
		}
	}
}

func TestHTTPClientLegacyFallbacks(t *testing.T) {
	legacyHandler := func(unsupportedReply func(w http.ResponseWriter, id json.RawMessage)) http.Handler {
		return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			raw, _ := io.ReadAll(r.Body)
			var req struct {
				ID     json.RawMessage `json:"id"`
				Method string          `json:"method"`
			}
			_ = json.Unmarshal(raw, &req)
			w.Header().Set("Content-Type", "application/json")
			switch req.Method {
			case "server/discover":
				unsupportedReply(w, req.ID)
			case "initialize":
				w.Header().Set(HeaderSessionID, "legacy-session")
				_ = json.NewEncoder(w).Encode(map[string]any{"jsonrpc": "2.0", "id": req.ID,
					"result": map[string]any{"protocolVersion": "2025-06-18", "capabilities": map[string]any{}}})
			case "notifications/initialized":
				w.WriteHeader(http.StatusAccepted)
			case "tools/list":
				if r.Header.Get(HeaderSessionID) != "legacy-session" {
					http.Error(w, "missing session", http.StatusBadRequest)
					return
				}
				_ = json.NewEncoder(w).Encode(map[string]any{"jsonrpc": "2.0", "id": req.ID,
					"result": map[string]any{"tools": []map[string]any{{"name": "legacy_tool", "inputSchema": map[string]any{"type": "object"}}}}})
			default:
				_ = json.NewEncoder(w).Encode(map[string]any{"jsonrpc": "2.0", "id": req.ID,
					"error": map[string]any{"code": -32601, "message": "unknown method"}})
			}
		})
	}

	// 旧版 Server 对 server/discover 返回 404 纯文本 → 回退 initialize 握手（携带 Mcp-Session-Id）
	plain := httptest.NewServer(legacyHandler(func(w http.ResponseWriter, _ json.RawMessage) {
		w.WriteHeader(http.StatusNotFound)
		_, _ = w.Write([]byte("unknown method"))
	}))
	defer plain.Close()
	client := NewHTTPClient(plain.URL, nil, nil)
	tools, err := client.ListTools(context.Background())
	if err != nil || len(tools) != 1 || tools[0].Name != "legacy_tool" {
		t.Fatalf("legacy fallback ListTools failed: %+v %v", tools, err)
	}
	if client.ProtocolVersion() != "2025-06-18" {
		t.Fatalf("expected legacy protocol version, got %q", client.ProtocolVersion())
	}

	// 旧版 Server 返回 HTTP 200 + JSON-RPC -32601（Method not found）→ 回退 initialize
	methodNotFound := httptest.NewServer(legacyHandler(func(w http.ResponseWriter, id json.RawMessage) {
		_ = json.NewEncoder(w).Encode(map[string]any{"jsonrpc": "2.0", "id": id,
			"error": map[string]any{"code": -32601, "message": "unknown method"}})
	}))
	defer methodNotFound.Close()
	client2 := NewHTTPClient(methodNotFound.URL, nil, nil)
	if tools, err := client2.ListTools(context.Background()); err != nil || len(tools) != 1 {
		t.Fatalf("legacy -32601 fallback failed: %+v %v", tools, err)
	}

	// 现代 Server 返回 UnsupportedProtocolVersionError 且只支持旧版 → 回退 initialize
	legacyOnly := httptest.NewServer(legacyHandler(func(w http.ResponseWriter, id json.RawMessage) {
		w.WriteHeader(http.StatusBadRequest)
		_ = json.NewEncoder(w).Encode(map[string]any{"jsonrpc": "2.0", "id": id,
			"error": map[string]any{"code": -32022, "message": "Unsupported protocol version",
				"data": map[string]any{"supported": []string{"2025-06-18"}, "requested": ProtocolModern}}})
	}))
	defer legacyOnly.Close()
	client3 := NewHTTPClient(legacyOnly.URL, nil, nil)
	if tools, err := client3.ListTools(context.Background()); err != nil || len(tools) != 1 {
		t.Fatalf("UnsupportedProtocolVersion fallback failed: %+v %v", tools, err)
	}

	// 现代 Server 不支持任何兼容版本 → 返回错误
	unsupported := httptest.NewServer(legacyHandler(func(w http.ResponseWriter, id json.RawMessage) {
		w.WriteHeader(http.StatusBadRequest)
		_ = json.NewEncoder(w).Encode(map[string]any{"jsonrpc": "2.0", "id": id,
			"error": map[string]any{"code": -32022, "message": "Unsupported protocol version",
				"data": map[string]any{"supported": []string{"1900-01-01"}, "requested": ProtocolModern}}})
	}))
	defer unsupported.Close()
	client4 := NewHTTPClient(unsupported.URL, nil, nil)
	if _, err := client4.ListTools(context.Background()); err == nil {
		t.Fatalf("expected unsupported protocol version error")
	}
}
