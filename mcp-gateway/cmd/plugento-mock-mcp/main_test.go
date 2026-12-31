package main

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
)

func rpcCall(t *testing.T, ts *httptest.Server, body map[string]any, headers map[string]string) (*http.Response, map[string]any) {
	t.Helper()
	raw, err := json.Marshal(body)
	if err != nil {
		t.Fatalf("marshal rpc: %v", err)
	}
	req, err := http.NewRequest(http.MethodPost, ts.URL+"/mcp", bytes.NewReader(raw))
	if err != nil {
		t.Fatalf("new request: %v", err)
	}
	req.Header.Set("Content-Type", "application/json")
	for key, value := range headers {
		req.Header.Set(key, value)
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatalf("do request: %v", err)
	}
	defer resp.Body.Close()
	payload, _ := io.ReadAll(resp.Body)
	out := map[string]any{}
	if len(strings.TrimSpace(string(payload))) > 0 {
		_ = json.Unmarshal(payload, &out)
	}
	return resp, out
}

func TestMockMCPToolsAndHeaders(t *testing.T) {
	ts := httptest.NewServer(newHandler())
	defer ts.Close()

	resp, out := rpcCall(t, ts, map[string]any{
		"jsonrpc": "2.0", "id": 1, "method": "initialize",
		"params": map[string]any{"protocolVersion": "2025-06-18"},
	}, nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("initialize status = %d", resp.StatusCode)
	}
	result, _ := out["result"].(map[string]any)
	if result == nil || result["protocolVersion"] != "2025-06-18" {
		t.Fatalf("unexpected initialize result: %+v", out)
	}
	// 通知返回 202
	resp, _ = rpcCall(t, ts, map[string]any{"jsonrpc": "2.0", "method": "notifications/initialized"}, nil)
	if resp.StatusCode != http.StatusAccepted {
		t.Fatalf("notification expected 202, got %d", resp.StatusCode)
	}

	resp, out = rpcCall(t, ts, map[string]any{"jsonrpc": "2.0", "id": 2, "method": "tools/list"}, nil)
	result, _ = out["result"].(map[string]any)
	tools, _ := result["tools"].([]any)
	if len(tools) < 8 {
		t.Fatalf("expected at least 8 mock tools, got %d", len(tools))
	}
	names := map[string]bool{}
	for _, item := range tools {
		tool, _ := item.(map[string]any)
		name, _ := tool["name"].(string)
		names[name] = true
	}
	for _, want := range []string{"echo", "get_time", "whoami", "add", "slow", "fail", "error", "make_artifact"} {
		if !names[want] {
			t.Fatalf("mock tools missing %s", want)
		}
	}

	_, out = rpcCall(t, ts, map[string]any{
		"jsonrpc": "2.0", "id": 3, "method": "tools/call",
		"params": map[string]any{"name": "echo", "arguments": map[string]any{"text": "hi"}},
	}, nil)
	result, _ = out["result"].(map[string]any)
	structured, _ := result["structuredContent"].(map[string]any)
	if structured["echo"] != "hi" {
		t.Fatalf("unexpected echo result: %+v", out)
	}

	_, out = rpcCall(t, ts, map[string]any{
		"jsonrpc": "2.0", "id": 4, "method": "tools/call",
		"params": map[string]any{"name": "whoami", "arguments": map[string]any{}},
	}, map[string]string{"Authorization": "Bearer mock-cc-42"})
	result, _ = out["result"].(map[string]any)
	structured, _ = result["structuredContent"].(map[string]any)
	if structured["authorization"] != "Bearer mock-cc-42" {
		t.Fatalf("whoami should report Authorization header: %+v", out)
	}

	_, out = rpcCall(t, ts, map[string]any{
		"jsonrpc": "2.0", "id": 5, "method": "tools/call",
		"params": map[string]any{"name": "error", "arguments": map[string]any{}},
	}, nil)
	rpcErr, _ := out["error"].(map[string]any)
	if rpcErr == nil {
		t.Fatalf("error tool should return JSON-RPC error: %+v", out)
	}
}

func TestMockOAuthTokenEndpoint(t *testing.T) {
	ts := httptest.NewServer(newHandler())
	defer ts.Close()
	postForm := func(form url.Values) (int, map[string]any) {
		req, err := http.NewRequest(http.MethodPost, ts.URL+"/oauth/token", strings.NewReader(form.Encode()))
		if err != nil {
			t.Fatalf("new request: %v", err)
		}
		req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatalf("do request: %v", err)
		}
		defer resp.Body.Close()
		out := map[string]any{}
		_ = json.NewDecoder(resp.Body).Decode(&out)
		return resp.StatusCode, out
	}

	status, out := postForm(url.Values{
		"grant_type": {"client_credentials"}, "client_id": {"cid"}, "client_secret": {"csec"},
		"requested_subject": {"42"},
	})
	if status != http.StatusOK || out["access_token"] != "mock-cc-42" {
		t.Fatalf("client_credentials with subject unexpected: %d %+v", status, out)
	}

	status, out = postForm(url.Values{
		"grant_type": {"urn:ietf:params:oauth:grant-type:token-exchange"}, "client_id": {"cid"},
		"subject_token": {"user-token-abc"},
	})
	token, _ := out["access_token"].(string)
	if status != http.StatusOK || !strings.HasPrefix(token, "mock-ex-") {
		t.Fatalf("token exchange unexpected: %d %+v", status, out)
	}

	status, out = postForm(url.Values{
		"grant_type": {"urn:ietf:params:oauth:grant-type:token-exchange"}, "client_id": {"cid"},
	})
	if status != http.StatusBadRequest || out["error"] != "invalid_request" {
		t.Fatalf("token exchange without subject_token expected 400: %d %+v", status, out)
	}
}

func modernParams(params map[string]any, withTasks bool) map[string]any {
	caps := map[string]any{}
	if withTasks {
		caps["extensions"] = map[string]any{"io.modelcontextprotocol/tasks": map[string]any{}}
	}
	out := map[string]any{"_meta": map[string]any{
		"io.modelcontextprotocol/protocolVersion":    "2026-07-28",
		"io.modelcontextprotocol/clientCapabilities": caps,
		"io.modelcontextprotocol/clientInfo":         map[string]any{"name": "mock-test", "version": "1.0.0"},
	}}
	for key, value := range params {
		out[key] = value
	}
	return out
}

func modernRPC(t *testing.T, ts *httptest.Server, id any, method string, params map[string]any, extraHeaders map[string]string) (*http.Response, map[string]any) {
	t.Helper()
	headers := map[string]string{"MCP-Protocol-Version": "2026-07-28", "Mcp-Method": method}
	if name, ok := params["name"].(string); ok && method == "tools/call" {
		headers["Mcp-Name"] = name
	}
	for key, value := range extraHeaders {
		if value == "" {
			delete(headers, key)
		} else {
			headers[key] = value
		}
	}
	return rpcCall(t, ts, map[string]any{"jsonrpc": "2.0", "id": id, "method": method, "params": params}, headers)
}

func TestMockModernDiscoverHeadersAndValidation(t *testing.T) {
	ts := httptest.NewServer(newHandler())
	defer ts.Close()

	resp, out := modernRPC(t, ts, 1, "server/discover", modernParams(nil, false), nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("discover status = %d: %+v", resp.StatusCode, out)
	}
	result, _ := out["result"].(map[string]any)
	if result["resultType"] != "complete" || result["ttlMs"] == nil || result["cacheScope"] != "public" {
		t.Fatalf("discover missing resultType/cache metadata: %+v", out)
	}
	versions, _ := result["supportedVersions"].([]any)
	foundModern := false
	for _, v := range versions {
		if v == "2026-07-28" {
			foundModern = true
		}
	}
	if !foundModern {
		t.Fatalf("discover supportedVersions missing 2026-07-28: %+v", result)
	}
	caps, _ := result["capabilities"].(map[string]any)
	extensions, _ := caps["extensions"].(map[string]any)
	if _, ok := extensions["io.modelcontextprotocol/tasks"]; !ok {
		t.Fatalf("discover capabilities missing tasks extension: %+v", caps)
	}

	_, out = modernRPC(t, ts, 2, "tools/list", modernParams(nil, false), nil)
	result, _ = out["result"].(map[string]any)
	if result["ttlMs"] == nil || result["cacheScope"] != "public" {
		t.Fatalf("tools/list missing CacheableResult metadata: %+v", out)
	}

	// Mcp-Name 与 body 不一致 → 400 + -32020
	resp, out = modernRPC(t, ts, 3, "tools/call",
		modernParams(map[string]any{"name": "echo", "arguments": map[string]any{"text": "hi"}}, false),
		map[string]string{"Mcp-Name": "other"})
	rpcErr, _ := out["error"].(map[string]any)
	if resp.StatusCode != http.StatusBadRequest || rpcErr == nil || rpcErr["code"] != float64(-32020) {
		t.Fatalf("header mismatch expected 400/-32020, got %d %+v", resp.StatusCode, out)
	}

	// 不支持的协议版本 → 400 + -32022 且列出 supported
	params := modernParams(nil, false)
	params["_meta"].(map[string]any)["io.modelcontextprotocol/protocolVersion"] = "1900-01-01"
	resp, out = rpcCall(t, ts, map[string]any{"jsonrpc": "2.0", "id": 4, "method": "server/discover", "params": params},
		map[string]string{"MCP-Protocol-Version": "1900-01-01", "Mcp-Method": "server/discover"})
	rpcErr, _ = out["error"].(map[string]any)
	if resp.StatusCode != http.StatusBadRequest || rpcErr == nil || rpcErr["code"] != float64(-32022) {
		t.Fatalf("unsupported version expected 400/-32022, got %d %+v", resp.StatusCode, out)
	}
	data, _ := rpcErr["data"].(map[string]any)
	if supported, _ := data["supported"].([]any); len(supported) == 0 {
		t.Fatalf("UnsupportedProtocolVersion must list supported versions: %+v", rpcErr)
	}
}

func TestMockModernMRTR(t *testing.T) {
	ts := httptest.NewServer(newHandler())
	defer ts.Close()

	_, out := modernRPC(t, ts, 1, "tools/call",
		modernParams(map[string]any{"name": "ask_confirm", "arguments": map[string]any{"action": "删除数据"}}, false), nil)
	result, _ := out["result"].(map[string]any)
	if result["resultType"] != "input_required" || result["requestState"] == nil {
		t.Fatalf("expected input_required result: %+v", out)
	}
	inputRequests, _ := result["inputRequests"].(map[string]any)
	confirm, _ := inputRequests["confirm"].(map[string]any)
	if confirm["method"] != "elicitation/create" {
		t.Fatalf("expected elicitation/create input request: %+v", result)
	}

	_, out = modernRPC(t, ts, 2, "tools/call", modernParams(map[string]any{
		"name": "ask_confirm", "arguments": map[string]any{"action": "删除数据"},
		"inputResponses": map[string]any{"confirm": map[string]any{
			"action": "accept", "content": map[string]any{"approved": true, "note": "已核对"},
		}},
		"requestState": "confirm:删除数据",
	}, false), nil)
	result, _ = out["result"].(map[string]any)
	if result["resultType"] != "complete" {
		t.Fatalf("expected complete after elicitation response: %+v", out)
	}
	structured, _ := result["structuredContent"].(map[string]any)
	if structured["approved"] != true || structured["note"] != "已核对" {
		t.Fatalf("unexpected confirmation structured content: %+v", structured)
	}
	content, _ := result["content"].([]any)
	first, _ := content[0].(map[string]any)
	if !strings.Contains(first["text"].(string), "已确认执行：删除数据") {
		t.Fatalf("unexpected confirmation text: %+v", content)
	}

	_, out = modernRPC(t, ts, 3, "tools/call",
		modernParams(map[string]any{"name": "ask_sampling", "arguments": map[string]any{"prompt": "法国的首都是哪里？"}}, false), nil)
	result, _ = out["result"].(map[string]any)
	inputRequests, _ = result["inputRequests"].(map[string]any)
	sample, _ := inputRequests["sample"].(map[string]any)
	if result["resultType"] != "input_required" || sample["method"] != "sampling/createMessage" {
		t.Fatalf("expected sampling input request: %+v", out)
	}
	_, out = modernRPC(t, ts, 4, "tools/call", modernParams(map[string]any{
		"name": "ask_sampling", "arguments": map[string]any{"prompt": "法国的首都是哪里？"},
		"inputResponses": map[string]any{"sample": map[string]any{
			"role": "assistant", "content": map[string]any{"type": "text", "text": "巴黎"}, "model": "mock-model",
		}},
	}, false), nil)
	result, _ = out["result"].(map[string]any)
	structured, _ = result["structuredContent"].(map[string]any)
	if result["resultType"] != "complete" || structured["answer"] != "巴黎" || structured["model"] != "mock-model" {
		t.Fatalf("unexpected sampling result: %+v", out)
	}
}

func TestMockTasksAndSubscriptions(t *testing.T) {
	ts := httptest.NewServer(newHandler())
	defer ts.Close()

	// 未声明 tasks 扩展 → 不返回任务句柄
	_, out := modernRPC(t, ts, 1, "tools/call",
		modernParams(map[string]any{"name": "start_task", "arguments": map[string]any{"seconds": 0}}, false), nil)
	result, _ := out["result"].(map[string]any)
	if result["resultType"] != "complete" || result["isError"] != true {
		t.Fatalf("task must not be returned to client without extension capability: %+v", out)
	}

	_, out = modernRPC(t, ts, 2, "tools/call",
		modernParams(map[string]any{"name": "start_task", "arguments": map[string]any{
			"seconds": 0, "message": "批量任务", "needs_input": true,
		}}, true), nil)
	result, _ = out["result"].(map[string]any)
	if result["resultType"] != "task" || result["status"] != "input_required" || result["taskId"] == nil {
		t.Fatalf("unexpected create task result: %+v", out)
	}
	taskID, _ := result["taskId"].(string)

	_, out = modernRPC(t, ts, 3, "tasks/get", modernParams(map[string]any{"taskId": taskID}, true), nil)
	result, _ = out["result"].(map[string]any)
	if result["status"] != "input_required" || result["inputRequests"] == nil {
		t.Fatalf("task should be input_required: %+v", out)
	}
	_, out = modernRPC(t, ts, 4, "tasks/update", modernParams(map[string]any{
		"taskId": taskID, "inputResponses": map[string]any{"confirm": map[string]any{"action": "accept"}},
	}, true), nil)
	if out["error"] != nil {
		t.Fatalf("tasks/update failed: %+v", out)
	}
	_, out = modernRPC(t, ts, 5, "tasks/get", modernParams(map[string]any{"taskId": taskID}, true), nil)
	result, _ = out["result"].(map[string]any)
	if result["status"] != "completed" {
		t.Fatalf("task should be completed after update: %+v", out)
	}
	completedResult, _ := result["result"].(map[string]any)
	structured, _ := completedResult["structuredContent"].(map[string]any)
	if structured["message"] != "批量任务" {
		t.Fatalf("unexpected task result: %+v", completedResult)
	}

	_, out = modernRPC(t, ts, 6, "tasks/cancel", modernParams(map[string]any{"taskId": taskID}, true), nil)
	if out["error"] != nil {
		t.Fatalf("tasks/cancel failed: %+v", out)
	}

	// subscriptions/listen：SSE 握手 ack → trigger_tools_changed 广播 notifications/tools/list_changed
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	listenParams := modernParams(map[string]any{"notifications": map[string]any{"toolsListChanged": true}}, true)
	rawBody, _ := json.Marshal(map[string]any{"jsonrpc": "2.0", "id": 9, "method": "subscriptions/listen", "params": listenParams})
	req, _ := http.NewRequestWithContext(ctx, http.MethodPost, ts.URL+"/mcp", bytes.NewReader(rawBody))
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("MCP-Protocol-Version", "2026-07-28")
	req.Header.Set("Mcp-Method", "subscriptions/listen")
	resp, err := http.DefaultClient.Do(req)
	if err != nil || resp.StatusCode != http.StatusOK {
		t.Fatalf("listen failed: %v %+v", err, resp)
	}
	defer resp.Body.Close()
	if !strings.Contains(resp.Header.Get("Content-Type"), "text/event-stream") {
		t.Fatalf("listen must return SSE: %s", resp.Header.Get("Content-Type"))
	}
	reader := bufio.NewReader(resp.Body)
	readEvent := func() string {
		for {
			line, err := reader.ReadString('\n')
			if err != nil {
				t.Fatalf("read listen stream: %v", err)
			}
			if strings.HasPrefix(line, "data:") {
				return strings.TrimSpace(strings.TrimPrefix(line, "data:"))
			}
		}
	}
	ackLine := readEvent()
	if !strings.Contains(ackLine, "notifications/subscriptions/acknowledged") || !strings.Contains(ackLine, `"io.modelcontextprotocol/subscriptionId":9`) {
		t.Fatalf("unexpected ack: %s", ackLine)
	}
	_, out = modernRPC(t, ts, 10, "tools/call",
		modernParams(map[string]any{"name": "trigger_tools_changed", "arguments": map[string]any{}}, false), nil)
	if out["result"] == nil {
		t.Fatalf("trigger_tools_changed failed: %+v", out)
	}
	changedLine := readEvent()
	if !strings.Contains(changedLine, "notifications/tools/list_changed") || !strings.Contains(changedLine, `"io.modelcontextprotocol/subscriptionId":9`) {
		t.Fatalf("unexpected list_changed notification: %s", changedLine)
	}
}
