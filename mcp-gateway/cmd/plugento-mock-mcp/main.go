// plugento-mock-mcp 是用于联调与演示的 Mock MCP Server：
// 暴露双栈 Streamable HTTP MCP 端点（/mcp：2026-07-28 无状态现代协议 + 2025-06-18 initialize 旧协议）、
// 模拟 OAuth 令牌端点（/oauth/token）与健康检查，方便在 Plugento MCP 网关里验证工具发现/调用、SSE 流转、
// 限流熔断、凭据/OAuth 注入、产物回调、MRTR（elicitation/sampling）、Tasks 扩展、subscriptions/listen 与 trace 透传。
package main

import (
	"context"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"os"
	"os/signal"
	"sort"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"time"
)

const (
	mockProtocolVersion       = "2025-06-18"
	mockModernProtocolVersion = "2026-07-28"
	mockServerName            = "plugento-mock-mcp"
	mockServerVersion         = "0.2.0"
	tasksExtensionID          = "io.modelcontextprotocol/tasks"
)

type rpcRequest struct {
	JSONRPC string          `json:"jsonrpc"`
	ID      json.RawMessage `json:"id"`
	Method  string          `json:"method"`
	Params  json.RawMessage `json:"params"`
}

type rpcError struct {
	Code    int    `json:"code"`
	Message string `json:"message"`
}

type mockServer struct {
	mu      sync.Mutex
	tasks   map[string]*mockTask
	taskSeq int
	subMu   sync.Mutex
	subs    map[string]chan struct{}
}

type mockTask struct {
	ID           string
	CreatedAt    time.Time
	LastUpdated  time.Time
	Duration     time.Duration
	Message      string
	NeedsInput   bool
	Fail         bool
	InputRequest map[string]any
	InputAnswers map[string]any
	Cancelled    bool
}

func main() {
	addr := strings.TrimSpace(os.Getenv("PLUGENTO_MOCK_MCP_ADDR"))
	if addr == "" {
		addr = "127.0.0.1:9200"
	}
	srv := &http.Server{
		Addr:              addr,
		Handler:           newHandler(),
		ReadHeaderTimeout: 10 * time.Second,
	}
	go func() {
		log.Printf("[mock-mcp] listening on %s (MCP=/mcp, OAuth=/oauth/token, health=/healthz)", addr)
		if err := srv.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			log.Fatalf("HTTP 服务异常: %v", err)
		}
	}()
	stop := make(chan os.Signal, 1)
	signal.Notify(stop, syscall.SIGINT, syscall.SIGTERM)
	<-stop
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	_ = srv.Shutdown(ctx)
}

func newHandler() http.Handler {
	srv := &mockServer{tasks: map[string]*mockTask{}, subs: map[string]chan struct{}{}}
	mux := http.NewServeMux()
	mux.HandleFunc("/healthz", handleHealth)
	mux.HandleFunc("/mcp", srv.handleMCP)
	mux.HandleFunc("/oauth/token", handleOAuthToken)
	return mux
}

func handleHealth(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		writeJSON(w, http.StatusMethodNotAllowed, map[string]any{"error": "method not allowed"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"status": "ok", "server": mockServerName,
		"protocolVersions": []string{mockModernProtocolVersion, mockProtocolVersion},
	})
}

// hasModernMeta 判断请求是否以 2026-07-28 无状态方式发起（params._meta 携带协议版本）。
func hasModernMeta(params json.RawMessage) bool {
	var payload struct {
		Meta map[string]any `json:"_meta"`
	}
	if err := json.Unmarshal(params, &payload); err != nil || payload.Meta == nil {
		return false
	}
	_, ok := payload.Meta["io.modelcontextprotocol/protocolVersion"].(string)
	return ok
}

func (s *mockServer) handleMCP(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		w.Header().Set("Allow", http.MethodPost)
		writeJSON(w, http.StatusMethodNotAllowed, map[string]any{"error": "method not allowed"})
		return
	}
	raw, err := io.ReadAll(io.LimitReader(r.Body, 4<<20))
	if err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "读取请求体失败"})
		return
	}
	var req rpcRequest
	if err := json.Unmarshal(raw, &req); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "请求体不是合法 JSON-RPC"})
		return
	}
	modern := req.Method != "initialize" && (hasModernMeta(req.Params) || req.Method == "server/discover" ||
		req.Method == "subscriptions/listen" || strings.HasPrefix(req.Method, "tasks/") ||
		r.Header.Get("Mcp-Method") != "" || r.Header.Get("MCP-Protocol-Version") != "")
	if modern {
		s.handleModernMCP(w, r, req)
		return
	}
	s.handleLegacyMCP(w, r, req)
}

func (s *mockServer) handleLegacyMCP(w http.ResponseWriter, r *http.Request, req rpcRequest) {
	// 通知（如 notifications/initialized）没有 id，按 Streamable HTTP 返回 202
	if len(req.ID) == 0 || req.Method == "notifications/initialized" {
		w.WriteHeader(http.StatusAccepted)
		return
	}
	writeResult := func(result any) {
		writeJSON(w, http.StatusOK, map[string]any{"jsonrpc": "2.0", "id": req.ID, "result": result})
	}
	writeRPCError := func(code int, message string) {
		writeJSON(w, http.StatusOK, map[string]any{
			"jsonrpc": "2.0", "id": req.ID,
			"error": map[string]any{"code": code, "message": message},
		})
	}
	switch req.Method {
	case "initialize":
		writeResult(map[string]any{
			"protocolVersion": mockProtocolVersion,
			"capabilities":    map[string]any{"tools": map[string]any{"listChanged": false}},
			"serverInfo":      map[string]any{"name": mockServerName, "version": mockServerVersion},
		})
	case "ping":
		writeResult(map[string]any{})
	case "tools/list":
		writeResult(map[string]any{"tools": mockTools()})
	case "tools/call":
		var params struct {
			Name      string         `json:"name"`
			Arguments map[string]any `json:"arguments"`
		}
		if err := json.Unmarshal(req.Params, &params); err != nil {
			writeRPCError(-32602, "tools/call 参数不合法")
			return
		}
		if params.Arguments == nil {
			params.Arguments = map[string]any{}
		}
		if isModernOnlyTool(params.Name) {
			writeResult(mockTextResult("工具 "+params.Name+" 需要 MCP 2026-07-28 协议（无状态 + MRTR/Tasks 扩展）", nil, true))
			return
		}
		result, rpcErr := s.callMockTool(r, params.Name, params.Arguments, nil)
		if rpcErr != nil {
			writeRPCError(rpcErr.Code, rpcErr.Message)
			return
		}
		delete(result, "resultType")
		delete(result, "_meta")
		writeResult(result)
	default:
		writeRPCError(-32601, "unknown method: "+req.Method)
	}
}

func parseParamsMap(raw json.RawMessage) map[string]any {
	out := map[string]any{}
	if len(raw) > 0 {
		_ = json.Unmarshal(raw, &out)
	}
	return out
}

// writeModernError 按 2026-07-28 Streamable HTTP 规范返回 HTTP 状态码 + JSON-RPC 错误。
func writeModernError(w http.ResponseWriter, status int, id json.RawMessage, code int, message string, data any) {
	errObj := map[string]any{"code": code, "message": message}
	if data != nil {
		errObj["data"] = data
	}
	writeJSON(w, status, map[string]any{"jsonrpc": "2.0", "id": id, "error": errObj})
}

func (s *mockServer) handleModernMCP(w http.ResponseWriter, r *http.Request, req rpcRequest) {
	params := parseParamsMap(req.Params)
	meta, _ := params["_meta"].(map[string]any)
	version, _ := meta["io.modelcontextprotocol/protocolVersion"].(string)
	if version == "" || meta["io.modelcontextprotocol/clientCapabilities"] == nil {
		writeModernError(w, http.StatusBadRequest, req.ID, -32602,
			"缺少必需的 _meta 字段（io.modelcontextprotocol/protocolVersion / clientCapabilities）", nil)
		return
	}
	if version != mockModernProtocolVersion {
		writeModernError(w, http.StatusBadRequest, req.ID, -32022, "Unsupported protocol version", map[string]any{
			"supported": []string{mockModernProtocolVersion, mockProtocolVersion},
			"requested": version,
		})
		return
	}
	if headerVersion := r.Header.Get("MCP-Protocol-Version"); headerVersion != version {
		writeModernError(w, http.StatusBadRequest, req.ID, -32020,
			fmt.Sprintf("Header mismatch: MCP-Protocol-Version header %q does not match body %q", headerVersion, version), nil)
		return
	}
	if headerMethod := r.Header.Get("Mcp-Method"); req.Method != "" && headerMethod != req.Method {
		writeModernError(w, http.StatusBadRequest, req.ID, -32020,
			fmt.Sprintf("Header mismatch: Mcp-Method header %q does not match body %q", headerMethod, req.Method), nil)
		return
	}
	if req.Method == "tools/call" {
		name, _ := params["name"].(string)
		if headerName := decodeHeaderValue(r.Header.Get("Mcp-Name")); headerName != name {
			writeModernError(w, http.StatusBadRequest, req.ID, -32020,
				fmt.Sprintf("Header mismatch: Mcp-Name header %q does not match body %q", r.Header.Get("Mcp-Name"), name), nil)
			return
		}
	}
	if len(req.ID) == 0 {
		w.WriteHeader(http.StatusAccepted)
		return
	}
	writeComplete := func(result map[string]any) {
		if _, ok := result["resultType"]; !ok {
			result["resultType"] = "complete"
		}
		result["_meta"] = map[string]any{"io.modelcontextprotocol/serverInfo": map[string]any{
			"name": mockServerName, "version": mockServerVersion,
		}}
		writeJSON(w, http.StatusOK, map[string]any{"jsonrpc": "2.0", "id": req.ID, "result": result})
	}
	writeRPCError := func(status int, code int, message string) {
		writeModernError(w, status, req.ID, code, message, nil)
	}
	switch req.Method {
	case "server/discover":
		writeComplete(map[string]any{
			"supportedVersions": []string{mockModernProtocolVersion, mockProtocolVersion},
			"capabilities": map[string]any{
				"tools":      map[string]any{"listChanged": true},
				"extensions": map[string]any{tasksExtensionID: map[string]any{}},
			},
			"instructions": "Plugento Mock MCP（2026-07-28 双栈）：支持 MRTR（elicitation/sampling）、Tasks 扩展与 subscriptions/listen。",
			"ttlMs":        300000,
			"cacheScope":   "public",
		})
	case "tools/list":
		writeComplete(map[string]any{
			"tools":      mockTools(),
			"ttlMs":      60000,
			"cacheScope": "public",
		})
	case "tools/call":
		name, _ := params["name"].(string)
		args, _ := params["arguments"].(map[string]any)
		if args == nil {
			args = map[string]any{}
		}
		result, rpcErr := s.callModernTool(r, name, args, params, meta)
		if rpcErr != nil {
			writeJSON(w, http.StatusOK, map[string]any{
				"jsonrpc": "2.0", "id": req.ID,
				"error": map[string]any{"code": rpcErr.Code, "message": rpcErr.Message},
			})
			return
		}
		writeComplete(result)
	case "tasks/get":
		taskID, _ := params["taskId"].(string)
		writeComplete(s.taskState(taskID))
	case "tasks/update":
		taskID, _ := params["taskId"].(string)
		responses, _ := params["inputResponses"].(map[string]any)
		s.updateTask(taskID, responses)
		writeComplete(map[string]any{})
	case "tasks/cancel":
		taskID, _ := params["taskId"].(string)
		s.cancelTask(taskID)
		writeComplete(map[string]any{})
	case "subscriptions/listen":
		s.handleListen(w, r, req, params)
	default:
		writeRPCError(http.StatusNotFound, -32601, "unknown method: "+req.Method)
	}
}

func decodeHeaderValue(value string) string {
	if strings.HasPrefix(value, "=?base64?") && strings.HasSuffix(value, "?=") {
		encoded := value[len("=?base64?") : len(value)-len("?=")]
		if raw, err := base64.StdEncoding.DecodeString(encoded); err == nil {
			return string(raw)
		}
	}
	return value
}

func clientSupportsTasks(meta map[string]any) bool {
	caps, _ := meta["io.modelcontextprotocol/clientCapabilities"].(map[string]any)
	extensions, _ := caps["extensions"].(map[string]any)
	if extensions == nil {
		return false
	}
	_, ok := extensions[tasksExtensionID]
	return ok
}

func (s *mockServer) handleListen(w http.ResponseWriter, r *http.Request, req rpcRequest, params map[string]any) {
	filter, _ := params["notifications"].(map[string]any)
	toolsChanged, _ := filter["toolsListChanged"].(bool)
	flusher, ok := w.(http.Flusher)
	if !ok {
		writeModernError(w, http.StatusInternalServerError, req.ID, -32603, "streaming unsupported", nil)
		return
	}
	w.Header().Set("Content-Type", "text/event-stream; charset=utf-8")
	w.Header().Set("Cache-Control", "no-cache")
	w.Header().Set("X-Accel-Buffering", "no")
	w.WriteHeader(http.StatusOK)
	subKey := string(req.ID)
	ack := map[string]any{
		"jsonrpc": "2.0",
		"method":  "notifications/subscriptions/acknowledged",
		"params": map[string]any{
			"_meta":         map[string]any{"io.modelcontextprotocol/subscriptionId": json.RawMessage(req.ID)},
			"notifications": map[string]any{"toolsListChanged": toolsChanged},
		},
	}
	rawAck, _ := json.Marshal(ack)
	_, _ = fmt.Fprintf(w, "data: %s\n\n", rawAck)
	flusher.Flush()
	if !toolsChanged {
		<-r.Context().Done()
		return
	}
	ch := make(chan struct{}, 4)
	s.subMu.Lock()
	s.subs[subKey] = ch
	s.subMu.Unlock()
	defer func() {
		s.subMu.Lock()
		delete(s.subs, subKey)
		s.subMu.Unlock()
	}()
	keepAlive := time.NewTicker(15 * time.Second)
	defer keepAlive.Stop()
	for {
		select {
		case <-r.Context().Done():
			return
		case <-ch:
			notification := map[string]any{
				"jsonrpc": "2.0",
				"method":  "notifications/tools/list_changed",
				"params": map[string]any{
					"_meta": map[string]any{"io.modelcontextprotocol/subscriptionId": json.RawMessage(req.ID)},
				},
			}
			raw, _ := json.Marshal(notification)
			if _, err := fmt.Fprintf(w, "data: %s\n\n", raw); err != nil {
				return
			}
			flusher.Flush()
		case <-keepAlive.C:
			if _, err := fmt.Fprint(w, ": ping\n\n"); err != nil {
				return
			}
			flusher.Flush()
		}
	}
}

func (s *mockServer) broadcastToolsChanged() {
	s.subMu.Lock()
	defer s.subMu.Unlock()
	for _, ch := range s.subs {
		select {
		case ch <- struct{}{}:
		default:
		}
	}
}

func (s *mockServer) createTask(args map[string]any) map[string]any {
	seconds := 0.2
	if value, ok := args["seconds"].(float64); ok {
		seconds = value
	}
	if seconds < 0 {
		seconds = 0
	}
	name, _ := args["message"].(string)
	if strings.TrimSpace(name) == "" {
		name = "模拟后台任务"
	}
	needsInput, _ := args["needs_input"].(bool)
	fail, _ := args["fail"].(bool)
	now := time.Now().UTC()
	s.mu.Lock()
	s.taskSeq++
	id := fmt.Sprintf("mock-task-%d", s.taskSeq)
	task := &mockTask{
		ID: id, CreatedAt: now, LastUpdated: now, Duration: time.Duration(seconds * float64(time.Second)),
		Message: name, NeedsInput: needsInput, Fail: fail,
	}
	if needsInput {
		task.InputRequest = map[string]any{
			"confirm": map[string]any{
				"method": "elicitation/create",
				"params": map[string]any{
					"mode":    "form",
					"message": "任务「" + name + "」需要确认后才能继续",
					"requestedSchema": map[string]any{
						"type": "object",
						"properties": map[string]any{
							"approved": map[string]any{"type": "boolean", "title": "确认继续"},
						},
						"required": []string{"approved"},
					},
				},
			},
		}
	}
	s.tasks[id] = task
	s.mu.Unlock()
	result := map[string]any{
		"resultType":     "task",
		"taskId":         id,
		"status":         "working",
		"createdAt":      now.Format(time.RFC3339Nano),
		"lastUpdatedAt":  now.Format(time.RFC3339Nano),
		"ttlMs":          600000,
		"pollIntervalMs": 200,
	}
	if needsInput {
		result["status"] = "input_required"
		result["statusMessage"] = "等待用户确认"
		result["inputRequests"] = task.InputRequest
	}
	return result
}

func (s *mockServer) taskState(taskID string) map[string]any {
	s.mu.Lock()
	task, ok := s.tasks[taskID]
	if !ok {
		s.mu.Unlock()
		return map[string]any{"taskId": taskID, "status": "failed", "createdAt": time.Now().UTC().Format(time.RFC3339Nano),
			"lastUpdatedAt": time.Now().UTC().Format(time.RFC3339Nano), "ttlMs": 0,
			"error": map[string]any{"code": -32602, "message": "未知任务：" + taskID}}
	}
	now := time.Now().UTC()
	out := map[string]any{
		"taskId":         task.ID,
		"status":         "working",
		"createdAt":      task.CreatedAt.Format(time.RFC3339Nano),
		"lastUpdatedAt":  task.LastUpdated.Format(time.RFC3339Nano),
		"ttlMs":          600000,
		"pollIntervalMs": 200,
	}
	switch {
	case task.Cancelled:
		out["status"] = "cancelled"
		out["statusMessage"] = "任务已取消"
	case task.NeedsInput:
		out["status"] = "input_required"
		out["statusMessage"] = "等待用户确认"
		out["inputRequests"] = task.InputRequest
	case now.Sub(task.CreatedAt) < task.Duration:
		out["status"] = "working"
		out["statusMessage"] = "执行中"
	case task.Fail:
		out["status"] = "failed"
		out["error"] = map[string]any{"code": -32000, "message": "模拟任务失败"}
	default:
		out["status"] = "completed"
		out["statusMessage"] = "已完成"
		out["result"] = map[string]any{
			"content": []map[string]any{{"type": "text", "text": "任务完成：" + task.Message}},
			"structuredContent": map[string]any{
				"taskId": task.ID, "message": task.Message, "inputResponses": task.InputAnswers,
			},
			"isError": false,
		}
	}
	s.mu.Unlock()
	return out
}

func (s *mockServer) updateTask(taskID string, responses map[string]any) {
	s.mu.Lock()
	defer s.mu.Unlock()
	task, ok := s.tasks[taskID]
	if !ok || task.Cancelled {
		return
	}
	if len(responses) > 0 {
		task.InputAnswers = responses
		task.NeedsInput = false
	}
	task.LastUpdated = time.Now().UTC()
}

func (s *mockServer) cancelTask(taskID string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if task, ok := s.tasks[taskID]; ok {
		task.Cancelled = true
		task.LastUpdated = time.Now().UTC()
	}
}

// completeModernResult 给现代结果补 resultType 与 serverInfo。
func completeModernResult(result map[string]any) map[string]any {
	if _, ok := result["resultType"]; !ok {
		result["resultType"] = "complete"
	}
	result["_meta"] = map[string]any{"io.modelcontextprotocol/serverInfo": map[string]any{
		"name": mockServerName, "version": mockServerVersion,
	}}
	return result
}

func inputRequiredResult(inputRequests map[string]any, requestState string) map[string]any {
	return completeModernResult(map[string]any{
		"resultType":    "input_required",
		"inputRequests": inputRequests,
		"requestState":  requestState,
	})
}

func isModernOnlyTool(name string) bool {
	switch name {
	case "ask_confirm", "ask_sampling", "start_task", "trigger_tools_changed":
		return true
	default:
		return false
	}
}

func (s *mockServer) callModernTool(r *http.Request, name string, args map[string]any, params map[string]any, meta map[string]any) (map[string]any, *rpcError) {
	inputResponses, _ := params["inputResponses"].(map[string]any)
	switch name {
	case "ask_confirm":
		action, _ := args["action"].(string)
		if strings.TrimSpace(action) == "" {
			action = "高风险写操作"
		}
		if response, ok := inputResponses["confirm"].(map[string]any); ok {
			approved := false
			note := ""
			if content, ok := response["content"].(map[string]any); ok {
				approved, _ = content["approved"].(bool)
				note, _ = content["note"].(string)
			}
			actionName, _ := response["action"].(string)
			if actionName == "" {
				actionName = "accept"
			}
			text := fmt.Sprintf("已确认执行：%s（elicitation=%s，approved=%v，note=%s）", action, actionName, approved, note)
			return completeModernResult(mockTextResult(text, map[string]any{
				"action": action, "elicitationAction": actionName, "approved": approved, "note": note,
			}, false)), nil
		}
		request := map[string]any{
			"confirm": map[string]any{
				"method": "elicitation/create",
				"params": map[string]any{
					"mode":    "form",
					"message": "确认执行「" + action + "」？",
					"requestedSchema": map[string]any{
						"type": "object",
						"properties": map[string]any{
							"approved": map[string]any{"type": "boolean", "title": "确认执行"},
							"note":     map[string]any{"type": "string", "title": "备注"},
						},
						"required": []string{"approved"},
					},
				},
			},
		}
		return inputRequiredResult(request, "confirm:"+action), nil
	case "ask_sampling":
		prompt, _ := args["prompt"].(string)
		if strings.TrimSpace(prompt) == "" {
			prompt = "法国的首都是哪里？"
		}
		if response, ok := inputResponses["sample"].(map[string]any); ok {
			text := ""
			if content, ok := response["content"].(map[string]any); ok {
				text, _ = content["text"].(string)
			}
			model, _ := response["model"].(string)
			return completeModernResult(mockTextResult("sampling 回复："+text, map[string]any{
				"prompt": prompt, "answer": text, "model": model,
			}, false)), nil
		}
		request := map[string]any{
			"sample": map[string]any{
				"method": "sampling/createMessage",
				"params": map[string]any{
					"messages": []map[string]any{{
						"role":    "user",
						"content": map[string]any{"type": "text", "text": prompt},
					}},
					"maxTokens": 128,
				},
			},
		}
		return inputRequiredResult(request, "sampling:"+prompt), nil
	case "start_task":
		if !clientSupportsTasks(meta) {
			return completeModernResult(mockTextResult("客户端未声明 io.modelcontextprotocol/tasks 扩展，无法返回任务句柄", nil, true)), nil
		}
		return completeModernResult(s.createTask(args)), nil
	case "trigger_tools_changed":
		s.broadcastToolsChanged()
		return completeModernResult(mockTextResult("已广播 notifications/tools/list_changed", map[string]any{"broadcast": true}, false)), nil
	}
	result, rpcErr := s.callMockTool(r, name, args, meta)
	if rpcErr != nil {
		return nil, rpcErr
	}
	return completeModernResult(result), nil
}

func mockTools() []map[string]any {
	readOnly := map[string]any{"readOnlyHint": true, "destructiveHint": false}
	writable := map[string]any{"readOnlyHint": false, "destructiveHint": false}
	return []map[string]any{
		{
			"name":        "echo",
			"description": "回显输入文本（只读，用于连通性与流转图测试）",
			"inputSchema": map[string]any{
				"type":       "object",
				"properties": map[string]any{"text": map[string]any{"type": "string", "description": "要回显的文本"}},
				"required":   []string{"text"},
			},
			"annotations": readOnly,
		},
		{
			"name":        "get_time",
			"description": "返回服务器当前时间（UTC / Unix 毫秒 / 本地时区，只读）",
			"inputSchema": map[string]any{"type": "object", "properties": map[string]any{}},
			"annotations": readOnly,
		},
		{
			"name":        "whoami",
			"description": "返回本次请求的 Authorization、请求头、_meta（含 traceparent 与协议版本）与 Mcp-Method/Mcp-Name，用于验证凭据注入、trace 透传与协议头",
			"inputSchema": map[string]any{"type": "object", "properties": map[string]any{}},
			"annotations": readOnly,
		},
		{
			"name":        "add",
			"description": "计算两个数字之和（只读）",
			"inputSchema": map[string]any{
				"type": "object",
				"properties": map[string]any{
					"a": map[string]any{"type": "number", "description": "加数 a"},
					"b": map[string]any{"type": "number", "description": "加数 b"},
				},
				"required": []string{"a", "b"},
			},
			"annotations": readOnly,
		},
		{
			"name":        "slow",
			"description": "等待指定秒数后返回（最多 30 秒，用于测试 SSE 实时流转、activeCalls 与超时）",
			"inputSchema": map[string]any{
				"type": "object",
				"properties": map[string]any{
					"seconds": map[string]any{"type": "number", "description": "等待秒数，默认 2，最大 30"},
					"message": map[string]any{"type": "string", "description": "返回的附加消息"},
				},
			},
			"annotations": readOnly,
		},
		{
			"name":        "fail",
			"description": "返回 isError=true 的业务失败（用于测试失败日志与流转图，不计入熔断）",
			"inputSchema": map[string]any{"type": "object", "properties": map[string]any{}},
			"annotations": writable,
		},
		{
			"name":        "error",
			"description": "返回 JSON-RPC 协议错误（用于测试连续失败触发熔断，默认阈值 5 次）",
			"inputSchema": map[string]any{"type": "object", "properties": map[string]any{}},
			"annotations": writable,
		},
		{
			"name":        "make_artifact",
			"description": "生成一个文本产物并经网关上传回调（需要真实 Run 上下文，例如从工作台对话调用）",
			"inputSchema": map[string]any{
				"type": "object",
				"properties": map[string]any{
					"name":    map[string]any{"type": "string", "description": "产物文件名，默认 mock-artifact.txt"},
					"content": map[string]any{"type": "string", "description": "产物文本内容"},
				},
			},
			"annotations": writable,
		},
		{
			"name":        "ask_confirm",
			"description": "MRTR 演示：首次返回 input_required（elicitation/create 确认表单），客户端携带 inputResponses 重试后返回确认结果（需要 MCP 2026-07-28）",
			"inputSchema": map[string]any{
				"type": "object",
				"properties": map[string]any{
					"action": map[string]any{"type": "string", "description": "需要用户确认的操作描述"},
				},
			},
			"annotations": writable,
		},
		{
			"name":        "ask_sampling",
			"description": "MRTR 演示：首次返回 input_required（sampling/createMessage），客户端（模型网关）回填 inputResponses 后返回模型文本（需要 MCP 2026-07-28）",
			"inputSchema": map[string]any{
				"type": "object",
				"properties": map[string]any{
					"prompt": map[string]any{"type": "string", "description": "采样提示词"},
				},
			},
			"annotations": readOnly,
		},
		{
			"name":        "start_task",
			"description": "Tasks 扩展演示：返回 resultType=task 的长任务句柄，客户端用 tasks/get 轮询、tasks/update 回填输入（需要 MCP 2026-07-28 与 io.modelcontextprotocol/tasks 能力）",
			"inputSchema": map[string]any{
				"type": "object",
				"properties": map[string]any{
					"seconds":     map[string]any{"type": "number", "description": "任务耗时秒数，默认 0.2"},
					"message":     map[string]any{"type": "string", "description": "任务描述"},
					"needs_input": map[string]any{"type": "boolean", "description": "为 true 时任务进入 input_required，等待 tasks/update"},
					"fail":        map[string]any{"type": "boolean", "description": "为 true 时任务最终 failed"},
				},
			},
			"annotations": writable,
		},
		{
			"name":        "trigger_tools_changed",
			"description": "向 subscriptions/listen 订阅者广播 notifications/tools/list_changed（需要 MCP 2026-07-28）",
			"inputSchema": map[string]any{"type": "object", "properties": map[string]any{}},
			"annotations": readOnly,
		},
	}
}

func (s *mockServer) callMockTool(r *http.Request, name string, args map[string]any, meta map[string]any) (map[string]any, *rpcError) {
	switch name {
	case "echo":
		text, _ := args["text"].(string)
		return mockTextResult("echo: "+text, map[string]any{"echo": text}, false), nil
	case "get_time":
		now := time.Now()
		zone, _ := now.Zone()
		return mockTextResult(now.UTC().Format(time.RFC3339), map[string]any{
			"utc":       now.UTC().Format(time.RFC3339),
			"unixMs":    now.UnixMilli(),
			"localTime": now.Format(time.RFC3339),
			"localZone": zone,
		}, false), nil
	case "whoami":
		auth := r.Header.Get("Authorization")
		headers := make(map[string][]string, len(r.Header))
		for key, values := range r.Header {
			headers[key] = append([]string(nil), values...)
		}
		text := "authorization=" + auth
		if strings.TrimSpace(auth) == "" {
			text = "authorization=(未携带 Authorization)"
		}
		return mockTextResult(text, map[string]any{
			"authorization": auth,
			"headers":       headers,
			"meta":          meta,
			"mcpMethod":     r.Header.Get("Mcp-Method"),
			"mcpName":       r.Header.Get("Mcp-Name"),
			"protocol":      r.Header.Get("MCP-Protocol-Version"),
		}, false), nil
	case "add":
		a, _ := args["a"].(float64)
		b, _ := args["b"].(float64)
		sum := a + b
		return mockTextResult(fmt.Sprintf("%g + %g = %g", a, b, sum), map[string]any{"a": a, "b": b, "sum": sum}, false), nil
	case "slow":
		secs := 2.0
		if value, ok := args["seconds"].(float64); ok {
			secs = value
		}
		if secs < 0 {
			secs = 0
		}
		if secs > 30 {
			secs = 30
		}
		message, _ := args["message"].(string)
		if strings.TrimSpace(message) == "" {
			message = "慢工具完成"
		}
		timer := time.NewTimer(time.Duration(secs * float64(time.Second)))
		defer timer.Stop()
		select {
		case <-timer.C:
		case <-r.Context().Done():
			return nil, &rpcError{Code: -32001, Message: "请求已取消或超时"}
		}
		return mockTextResult(fmt.Sprintf("已等待 %.1f 秒：%s", secs, message), map[string]any{
			"sleptSeconds": secs, "message": message,
		}, false), nil
	case "fail":
		return mockTextResult("模拟工具业务失败（isError=true），用于测试失败日志与流转图", nil, true), nil
	case "error":
		return nil, &rpcError{Code: -32000, Message: "模拟上游协议错误（用于测试熔断）"}
	case "make_artifact":
		fileName, _ := args["name"].(string)
		if strings.TrimSpace(fileName) == "" {
			fileName = "mock-artifact.txt"
		}
		content, _ := args["content"].(string)
		if content == "" {
			content = "hello from " + mockServerName + "\n"
		}
		encoded := base64.StdEncoding.EncodeToString([]byte(content))
		message := fmt.Sprintf("已生成产物：%s（%d 字节）", fileName, len(content))
		return mockTextResult(message, map[string]any{
			"message": message,
			"artifacts": []map[string]any{{
				"name":        fileName,
				"contentType": "text/plain; charset=utf-8",
				"dataBase64":  encoded,
			}},
		}, false), nil
	default:
		return nil, &rpcError{Code: -32602, Message: "未知工具：" + name}
	}
}

func mockTextResult(text string, structured map[string]any, isError bool) map[string]any {
	result := map[string]any{
		"content": []map[string]any{{"type": "text", "text": text}},
		"isError": isError,
	}
	if structured != nil {
		result["structuredContent"] = structured
	}
	return result
}

// handleOAuthToken 模拟 OAuth 令牌端点：支持 client_credentials 与 RFC 8693 token-exchange（含 OBO 用户参数）。
func handleOAuthToken(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		w.Header().Set("Allow", http.MethodPost)
		writeJSON(w, http.StatusMethodNotAllowed, map[string]any{"error": "invalid_request", "error_description": "只支持 POST"})
		return
	}
	if err := r.ParseForm(); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "invalid_request", "error_description": "表单解析失败"})
		return
	}
	clientID := strings.TrimSpace(r.PostForm.Get("client_id"))
	if clientID == "" {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "invalid_client", "error_description": "缺少 client_id"})
		return
	}
	grantType := strings.TrimSpace(r.PostForm.Get("grant_type"))
	var token string
	var subject string
	switch grantType {
	case "client_credentials":
		paramName, subjectValue := firstSubjectParam(r.PostForm)
		token = "mock-cc"
		if subjectValue != "" {
			token = "mock-cc-" + subjectValue
			subject = paramName + "=" + subjectValue
		}
	case "urn:ietf:params:oauth:grant-type:token-exchange":
		subjectToken := strings.TrimSpace(r.PostForm.Get("subject_token"))
		if subjectToken == "" {
			writeJSON(w, http.StatusBadRequest, map[string]any{"error": "invalid_request", "error_description": "缺少 subject_token"})
			return
		}
		token = "mock-ex-" + shortDigest(subjectToken)
		subject = "subject_token=" + shortDigest(subjectToken)
	default:
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "unsupported_grant_type", "error_description": "不支持的 grant_type：" + grantType})
		return
	}
	log.Printf("[mock-mcp] issued token grant_type=%s client_id=%s subject=%s", grantType, clientID, subject)
	writeJSON(w, http.StatusOK, map[string]any{
		"access_token": token,
		"token_type":   "Bearer",
		"expires_in":   3600,
		"scope":        r.PostForm.Get("scope"),
	})
}

var oauthKnownFields = map[string]bool{
	"grant_type": true, "client_id": true, "client_secret": true, "scope": true, "audience": true,
	"subject_token": true, "subject_token_type": true, "requested_token_type": true,
}

// firstSubjectParam 取第一个非标准的用户参数（如 requested_subject / login_hint）作为 OBO 主体。
func firstSubjectParam(form map[string][]string) (string, string) {
	keys := make([]string, 0, len(form))
	for key := range form {
		if oauthKnownFields[key] {
			continue
		}
		keys = append(keys, key)
	}
	sort.Strings(keys)
	for _, key := range keys {
		if value := strings.TrimSpace(firstValue(form[key])); value != "" {
			return key, sanitizeTokenPart(value)
		}
	}
	return "", ""
}

func firstValue(values []string) string {
	if len(values) == 0 {
		return ""
	}
	return values[0]
}

func sanitizeTokenPart(value string) string {
	var b strings.Builder
	for _, ch := range value {
		if (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9') || ch == '-' || ch == '_' || ch == '.' {
			b.WriteRune(ch)
		} else {
			b.WriteString(strconv.Itoa(int(ch)))
		}
	}
	return b.String()
}

func shortDigest(value string) string {
	sum := sha256.Sum256([]byte(value))
	return hex.EncodeToString(sum[:4])
}

func writeJSON(w http.ResponseWriter, status int, payload any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(payload)
}
