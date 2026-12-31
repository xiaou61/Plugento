package mcp

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"strings"
	"sync"
	"sync/atomic"

	"github.com/xiaou61/plugento/mcp-gateway/internal/domain"
)

// HTTPClient 通过 Streamable HTTP（JSON 或 SSE 响应）连接远程 MCP Server。
// 双栈：首次连接先以 2026-07-28 无状态请求（_meta 携带协议版本与客户端能力）探测 server/discover，
// 现代 Server 直接无状态调用；旧版 Server 回退 2025-06-18 initialize 握手 + Mcp-Session-Id。
type HTTPClient struct {
	url            string
	headers        map[string]string
	client         *http.Client
	headerProvider func(ctx context.Context) (map[string]string, error)

	mu              sync.Mutex
	era             string // "" 未协商 | "modern" | "legacy"
	sessionID       string
	protocolVersion string
	initialized     bool
	discover        DiscoverResult
	hasDiscover     bool
	headerHints     map[string][]xHeaderHint
	cacheMetadata   CacheMetadata
	closed          atomic.Bool
	nextID          atomic.Int64
	lastErr         atomic.Value
}

func NewHTTPClient(url string, headers map[string]string, client *http.Client) *HTTPClient {
	return NewHTTPClientWithProvider(url, headers, client, nil)
}

// NewHTTPClientWithProvider 支持按请求上下文动态注入请求头（如 OAuth/OBO Bearer Token），动态头覆盖静态头。
func NewHTTPClientWithProvider(url string, headers map[string]string, client *http.Client,
	provider func(ctx context.Context) (map[string]string, error)) *HTTPClient {
	if client == nil {
		client = http.DefaultClient
	}
	copied := make(map[string]string, len(headers))
	for key, value := range headers {
		copied[key] = value
	}
	return &HTTPClient{url: url, headers: copied, client: client, headerProvider: provider}
}

func (c *HTTPClient) Closed() bool { return c.closed.Load() }

func (c *HTTPClient) LastError() string {
	if value, ok := c.lastErr.Load().(string); ok {
		return value
	}
	return ""
}

func (c *HTTPClient) setLastError(err error) {
	if err != nil {
		c.lastErr.Store(err.Error())
	}
}

func (c *HTTPClient) Close() error {
	c.closed.Store(true)
	return nil
}

func (c *HTTPClient) ProtocolVersion() string {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.protocolVersion
}

func (c *HTTPClient) ToolsCacheInfo() CacheMetadata {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.cacheMetadata
}

func (c *HTTPClient) ListTools(ctx context.Context) ([]domain.Tool, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if err := c.ensureReadyLocked(ctx); err != nil {
		c.setLastError(err)
		return nil, err
	}
	out := make([]domain.Tool, 0)
	cursor := ""
	hints := map[string][]xHeaderHint{}
	var cache CacheMetadata
	for page := 0; page < maxToolsPages; page++ {
		params := map[string]any{}
		if cursor != "" {
			params["cursor"] = cursor
		}
		raw, err := c.requestLocked(ctx, "tools/list", params, "")
		if err != nil {
			c.setLastError(err)
			return nil, err
		}
		tools, next, pageHints, pageCache, err := parseToolsResult(raw)
		if err != nil {
			c.setLastError(err)
			return nil, err
		}
		for key, value := range pageHints {
			hints[key] = value
		}
		if page == 0 {
			cache = pageCache
		}
		out = append(out, tools...)
		if next == "" {
			break
		}
		cursor = next
	}
	c.headerHints = hints
	c.cacheMetadata = cache
	return out, nil
}

func (c *HTTPClient) CallTool(ctx context.Context, name string, arguments json.RawMessage) (CallResult, error) {
	return c.callToolWithInput(ctx, name, arguments, nil, "")
}

// ContinueCall 以 MRTR 语义重试原请求：携带 inputResponses 与 requestState（JSON-RPC id 为全新请求）。
func (c *HTTPClient) ContinueCall(ctx context.Context, name string, arguments json.RawMessage, inputResponses json.RawMessage, requestState string) (CallResult, error) {
	return c.callToolWithInput(ctx, name, arguments, inputResponses, requestState)
}

func (c *HTTPClient) callToolWithInput(ctx context.Context, name string, arguments json.RawMessage, inputResponses json.RawMessage, requestState string) (CallResult, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if err := c.ensureReadyLocked(ctx); err != nil {
		c.setLastError(err)
		return CallResult{}, err
	}
	raw, err := c.requestLocked(ctx, "tools/call", toolsCallParamsWithInput(name, arguments, inputResponses, requestState), name)
	if err != nil {
		c.setLastError(err)
		return CallResult{}, err
	}
	result, err := ParseCallResult(raw)
	if err != nil {
		c.setLastError(err)
		return CallResult{}, err
	}
	return result, nil
}

func (c *HTTPClient) GetTask(ctx context.Context, taskID string) (TaskState, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if err := c.ensureReadyLocked(ctx); err != nil {
		c.setLastError(err)
		return TaskState{}, err
	}
	raw, err := c.requestLocked(ctx, "tasks/get", map[string]any{"taskId": taskID}, "")
	if err != nil {
		c.setLastError(err)
		return TaskState{}, err
	}
	return ParseTaskState(raw)
}

func (c *HTTPClient) UpdateTask(ctx context.Context, taskID string, inputResponses json.RawMessage) error {
	c.mu.Lock()
	defer c.mu.Unlock()
	if err := c.ensureReadyLocked(ctx); err != nil {
		c.setLastError(err)
		return err
	}
	_, err := c.requestLocked(ctx, "tasks/update", tasksUpdateParams(taskID, inputResponses), "")
	if err != nil {
		c.setLastError(err)
	}
	return err
}

func (c *HTTPClient) CancelTask(ctx context.Context, taskID string) error {
	c.mu.Lock()
	defer c.mu.Unlock()
	if err := c.ensureReadyLocked(ctx); err != nil {
		c.setLastError(err)
		return err
	}
	_, err := c.requestLocked(ctx, "tasks/cancel", map[string]any{"taskId": taskID}, "")
	if err != nil {
		c.setLastError(err)
	}
	return err
}

func (c *HTTPClient) Discover(ctx context.Context) (DiscoverResult, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if err := c.ensureReadyLocked(ctx); err != nil {
		c.setLastError(err)
		return DiscoverResult{}, err
	}
	if c.hasDiscover && len(c.discover.SupportedVersions) > 0 {
		return c.discover, nil
	}
	if c.era == "legacy" {
		return DiscoverResult{
			ResultType:        ResultTypeComplete,
			SupportedVersions: []string{c.protocolVersion},
		}, nil
	}
	raw, err := c.doModernLocked(ctx, "server/discover", "", nil, nil)
	if err != nil {
		c.setLastError(err)
		return DiscoverResult{}, err
	}
	discover, err := parseDiscoverResult(raw)
	if err != nil {
		c.setLastError(err)
		return DiscoverResult{}, err
	}
	if discover.ResultType == "" {
		discover.ResultType = ResultTypeComplete
	}
	c.discover = discover
	c.hasDiscover = true
	return discover, nil
}

// Listen 打开 subscriptions/listen 长连接（仅 2026-07-28 现代协议），把流上的通知交给 handler；
// 连接被关闭（ctx 取消/流结束/优雅 complete 响应）时返回。
func (c *HTTPClient) Listen(ctx context.Context, filter SubscriptionFilter, handler NotificationHandler) error {
	c.mu.Lock()
	if err := c.ensureReadyLocked(ctx); err != nil {
		c.mu.Unlock()
		return err
	}
	if c.era != "modern" {
		c.mu.Unlock()
		return fmt.Errorf("subscriptions/listen 仅支持 MCP 2026-07-28 现代协议")
	}
	version := c.protocolVersion
	c.mu.Unlock()

	id := c.nextID.Add(1)
	params := withRequestMeta(map[string]any{"notifications": filter}, BuildRequestMeta(ctx, version))
	payload := rpcRequest{JSONRPC: "2.0", ID: id, Method: "subscriptions/listen", Params: params}
	body, err := json.Marshal(payload)
	if err != nil {
		return err
	}
	headers := map[string]string{
		HeaderProtocolVersion: version,
		HeaderMethod:          "subscriptions/listen",
	}
	resp, err := c.post(ctx, body, headers)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode >= 400 {
		raw, _ := io.ReadAll(io.LimitReader(resp.Body, 4096))
		return fmt.Errorf("subscriptions/listen 失败（HTTP %d）：%s", resp.StatusCode, strings.TrimSpace(string(raw)))
	}
	scanner := bufio.NewScanner(resp.Body)
	scanner.Buffer(make([]byte, 64*1024), 4*1024*1024)
	var dataLines []string
	dispatch := func() (bool, error) {
		if len(dataLines) == 0 {
			return false, nil
		}
		data := strings.Join(dataLines, "\n")
		dataLines = dataLines[:0]
		var message rpcResponse
		if err := json.Unmarshal([]byte(data), &message); err != nil {
			return false, nil
		}
		if message.Method != "" {
			if handler != nil {
				handler(message.Method, message.Params)
			}
			return false, nil
		}
		if len(message.ID) > 0 {
			var msgID int64
			if json.Unmarshal(message.ID, &msgID) == nil && msgID == id {
				if message.Error != nil {
					return true, message.err()
				}
				return true, nil
			}
		}
		return false, nil
	}
	for scanner.Scan() {
		line := scanner.Text()
		if line == "" {
			done, err := dispatch()
			if err != nil {
				return err
			}
			if done {
				return nil
			}
			continue
		}
		if strings.HasPrefix(line, "data:") {
			dataLines = append(dataLines, strings.TrimSpace(strings.TrimPrefix(line, "data:")))
		}
	}
	done, err := dispatch()
	if err != nil {
		return err
	}
	if done {
		return nil
	}
	if scanErr := scanner.Err(); scanErr != nil {
		if ctx.Err() != nil {
			return ctx.Err()
		}
		return scanErr
	}
	if ctx.Err() != nil {
		return ctx.Err()
	}
	return nil
}

func (c *HTTPClient) ReadResource(ctx context.Context, uri string) (domain.ResourceContent, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if err := c.ensureReadyLocked(ctx); err != nil {
		c.setLastError(err)
		return domain.ResourceContent{}, err
	}
	raw, err := c.requestLocked(ctx, "resources/read", map[string]any{"uri": uri}, "")
	if err != nil {
		c.setLastError(err)
		return domain.ResourceContent{}, err
	}
	content, err := parseResourceContent(raw, uri)
	if err != nil {
		c.setLastError(err)
		return domain.ResourceContent{}, err
	}
	return content, nil
}

// ensureReadyLocked 协商协议时代与版本：现代 Server 直接无状态调用，旧版 Server 回退 initialize 握手。
func (c *HTTPClient) ensureReadyLocked(ctx context.Context) error {
	if c.closed.Load() {
		return fmt.Errorf("MCP HTTP 客户端已关闭")
	}
	if c.initialized {
		return nil
	}
	if err := c.negotiateLocked(ctx); err != nil {
		return err
	}
	if c.era == "modern" {
		c.initialized = true
	}
	return nil
}

type rpcExchange struct {
	status      int
	header      http.Header
	response    rpcResponse
	hasResponse bool
}

func (c *HTTPClient) negotiateLocked(ctx context.Context) error {
	params := withRequestMeta(nil, BuildRequestMeta(ctx, ProtocolModern))
	id := c.nextID.Add(1)
	payload := rpcRequest{JSONRPC: "2.0", ID: id, Method: "server/discover", Params: params}
	body, err := json.Marshal(payload)
	if err != nil {
		return err
	}
	headers := map[string]string{
		HeaderProtocolVersion: ProtocolModern,
		HeaderMethod:          "server/discover",
	}
	ex, exchangeErr := c.exchange(ctx, id, body, headers)
	if exchangeErr == nil && ex.hasResponse {
		if ex.response.Error != nil {
			code := ex.response.Error.Code
			switch {
			case code == ErrorCodeUnsupportedProtocol:
				supported := parseSupportedVersions(ex.response.Error.Data)
				if chosen := chooseModernVersion(supported); chosen != "" {
					c.era = "modern"
					c.protocolVersion = chosen
					return nil
				}
				if hasLegacyVersion(supported) {
					return c.legacyInitializeLocked(ctx, pickLegacyVersion(supported))
				}
				return fmt.Errorf("MCP Server 不支持协议版本 %s（支持：%v）", ProtocolModern, supported)
			case (code == ErrorCodeMethodNotFound && ex.status == http.StatusNotFound) || isRecognizedModernError(code):
				// 现代 Server 以规范保留错误码拒绝探测：仍按 2026-07-28 直接请求（不降级为 legacy）。
				c.era = "modern"
				c.protocolVersion = ProtocolModern
				return nil
			default:
				return c.legacyInitializeLocked(ctx, ProtocolLegacy)
			}
		}
		discover, parseErr := parseDiscoverResult(ex.response.Result)
		if parseErr == nil && len(discover.SupportedVersions) > 0 {
			if chosen := chooseModernVersion(discover.SupportedVersions); chosen != "" {
				c.era = "modern"
				c.protocolVersion = chosen
				discover.ResultType = ResultTypeComplete
				c.discover = discover
				c.hasDiscover = true
				return nil
			}
			if hasLegacyVersion(discover.SupportedVersions) {
				return c.legacyInitializeLocked(ctx, pickLegacyVersion(discover.SupportedVersions))
			}
			return fmt.Errorf("MCP Server 支持的协议版本不兼容：%v", discover.SupportedVersions)
		}
		return c.legacyInitializeLocked(ctx, ProtocolLegacy)
	}
	if exchangeErr != nil && c.closed.Load() {
		return exchangeErr
	}
	return c.legacyInitializeLocked(ctx, ProtocolLegacy)
}

func (c *HTTPClient) legacyInitializeLocked(ctx context.Context, requestedVersion string) error {
	raw, err := c.sendLegacy(ctx, "initialize", map[string]any{
		"protocolVersion": requestedVersion,
		"capabilities":    map[string]any{},
		"clientInfo":      map[string]any{"name": clientName, "version": clientVersion},
	}, true)
	if err != nil {
		return err
	}
	var initResult struct {
		ProtocolVersion string          `json:"protocolVersion"`
		Capabilities    json.RawMessage `json:"capabilities"`
		ServerInfo      *Implementation `json:"serverInfo"`
		Instructions    string          `json:"instructions"`
	}
	_ = json.Unmarshal(raw, &initResult)
	negotiated := initResult.ProtocolVersion
	if negotiated == "" {
		negotiated = requestedVersion
	}
	c.era = "legacy"
	c.protocolVersion = negotiated
	c.discover = DiscoverResult{
		ResultType:        ResultTypeComplete,
		SupportedVersions: []string{negotiated},
		Capabilities:      initResult.Capabilities,
		ServerInfo:        initResult.ServerInfo,
		Instructions:      initResult.Instructions,
	}
	c.hasDiscover = true
	if err := c.notifyLegacy(ctx, "notifications/initialized"); err != nil {
		return err
	}
	c.initialized = true
	return nil
}

func (c *HTTPClient) requestLocked(ctx context.Context, method string, params any, name string) (json.RawMessage, error) {
	if c.era == "modern" {
		return c.doModernLocked(ctx, method, name, params, nil)
	}
	return c.sendLegacy(ctx, method, params, false)
}

func (c *HTTPClient) doModernLocked(ctx context.Context, method, name string, params any, extraHeaders map[string]string) (json.RawMessage, error) {
	merged := withRequestMeta(params, BuildRequestMeta(ctx, c.protocolVersion))
	var arguments json.RawMessage
	if method == "tools/call" {
		if raw, ok := merged["arguments"]; ok && raw != nil {
			if encoded, err := json.Marshal(raw); err == nil {
				arguments = encoded
			}
		}
	}
	id := c.nextID.Add(1)
	payload := rpcRequest{JSONRPC: "2.0", ID: id, Method: method, Params: merged}
	body, err := json.Marshal(payload)
	if err != nil {
		return nil, err
	}
	headers := map[string]string{
		HeaderProtocolVersion: c.protocolVersion,
		HeaderMethod:          method,
	}
	if name != "" {
		headers[HeaderName] = EncodeHeaderValue(name)
	}
	if method == "tools/call" && name != "" {
		for key, value := range extractXHeaderValues(c.headerHints[name], arguments) {
			headers[key] = value
		}
	}
	for key, value := range extraHeaders {
		headers[key] = value
	}
	ex, err := c.exchange(ctx, id, body, headers)
	if err != nil {
		return nil, err
	}
	if ex.response.Error != nil {
		return nil, ex.response.err()
	}
	result := ex.response.Result
	if len(result) == 0 {
		result = json.RawMessage(`{}`)
	}
	return result, nil
}

func (c *HTTPClient) sendLegacy(ctx context.Context, method string, params any, captureSession bool) (json.RawMessage, error) {
	id := c.nextID.Add(1)
	payload := rpcRequest{JSONRPC: "2.0", ID: id, Method: method, Params: params}
	body, err := json.Marshal(payload)
	if err != nil {
		return nil, err
	}
	headers := map[string]string{}
	if c.sessionID != "" {
		headers[HeaderSessionID] = c.sessionID
	}
	if c.protocolVersion != "" {
		headers[HeaderProtocolVersion] = c.protocolVersion
	}
	ex, err := c.exchange(ctx, id, body, headers)
	if err != nil {
		return nil, err
	}
	if captureSession {
		if session := ex.header.Get(HeaderSessionID); session != "" {
			c.sessionID = session
		}
	}
	if ex.response.Error != nil {
		return nil, ex.response.err()
	}
	result := ex.response.Result
	if len(result) == 0 {
		result = json.RawMessage(`{}`)
	}
	return result, nil
}

func (c *HTTPClient) notifyLegacy(ctx context.Context, method string) error {
	payload := rpcNotification{JSONRPC: "2.0", Method: method}
	body, err := json.Marshal(payload)
	if err != nil {
		return err
	}
	headers := map[string]string{}
	if c.sessionID != "" {
		headers[HeaderSessionID] = c.sessionID
	}
	if c.protocolVersion != "" {
		headers[HeaderProtocolVersion] = c.protocolVersion
	}
	resp, err := c.post(ctx, body, headers)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode >= 400 {
		raw, _ := io.ReadAll(io.LimitReader(resp.Body, 4096))
		return fmt.Errorf("MCP 通知失败（HTTP %d）：%s", resp.StatusCode, strings.TrimSpace(string(raw)))
	}
	return nil
}

func (c *HTTPClient) exchange(ctx context.Context, id int64, body []byte, extraHeaders map[string]string) (rpcExchange, error) {
	resp, err := c.post(ctx, body, extraHeaders)
	if err != nil {
		return rpcExchange{}, err
	}
	defer resp.Body.Close()
	out := rpcExchange{status: resp.StatusCode, header: resp.Header}
	if resp.StatusCode >= 400 {
		raw, _ := io.ReadAll(io.LimitReader(resp.Body, 64<<10))
		var response rpcResponse
		if json.Unmarshal(bytes.TrimSpace(raw), &response) == nil && response.Error != nil {
			out.response = response
			out.hasResponse = true
			return out, nil
		}
		return rpcExchange{}, fmt.Errorf("MCP 请求失败（HTTP %d）：%s", resp.StatusCode, strings.TrimSpace(string(raw)))
	}
	contentType := strings.ToLower(resp.Header.Get("Content-Type"))
	if strings.Contains(contentType, "text/event-stream") {
		raw, err := readSSEResponse(resp.Body, id)
		if err != nil {
			return rpcExchange{}, err
		}
		out.response = rpcResponse{JSONRPC: "2.0", Result: raw}
		out.hasResponse = true
		return out, nil
	}
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
	if err != nil {
		return rpcExchange{}, err
	}
	if len(bytes.TrimSpace(raw)) == 0 {
		return rpcExchange{}, fmt.Errorf("MCP 响应为空（HTTP %d）", resp.StatusCode)
	}
	var response rpcResponse
	if err := json.Unmarshal(raw, &response); err != nil {
		return rpcExchange{}, fmt.Errorf("解析 MCP 响应失败：%w", err)
	}
	out.response = response
	out.hasResponse = true
	return out, nil
}

func readSSEResponse(body io.Reader, targetID int64) (json.RawMessage, error) {
	scanner := bufio.NewScanner(body)
	scanner.Buffer(make([]byte, 64*1024), 4*1024*1024)
	var dataLines []string
	handleEvent := func() (json.RawMessage, bool, error) {
		if len(dataLines) == 0 {
			return nil, false, nil
		}
		data := strings.Join(dataLines, "\n")
		dataLines = dataLines[:0]
		var response rpcResponse
		if err := json.Unmarshal([]byte(data), &response); err != nil {
			return nil, false, nil
		}
		if response.Method != "" && len(response.ID) == 0 {
			return nil, false, nil
		}
		var id int64
		if len(response.ID) > 0 {
			if err := json.Unmarshal(response.ID, &id); err != nil {
				return nil, false, nil
			}
		}
		if id != targetID {
			return nil, false, nil
		}
		if err := response.err(); err != nil {
			return nil, true, err
		}
		if len(response.Result) == 0 {
			response.Result = json.RawMessage(`{}`)
		}
		return response.Result, true, nil
	}
	for scanner.Scan() {
		line := scanner.Text()
		if line == "" {
			if raw, done, err := handleEvent(); err != nil {
				return nil, err
			} else if done {
				return raw, nil
			}
			continue
		}
		if strings.HasPrefix(line, "data:") {
			dataLines = append(dataLines, strings.TrimSpace(strings.TrimPrefix(line, "data:")))
		}
	}
	if err := scanner.Err(); err != nil {
		return nil, err
	}
	if raw, done, err := handleEvent(); err != nil {
		return nil, err
	} else if done {
		return raw, nil
	}
	return nil, fmt.Errorf("SSE 流结束但未收到 MCP 响应")
}

func (c *HTTPClient) post(ctx context.Context, body []byte, extraHeaders map[string]string) (*http.Response, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, c.url, bytes.NewReader(body))
	if err != nil {
		return nil, err
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Accept", "application/json, text/event-stream")
	trace := TraceContextFrom(ctx)
	if trace.Traceparent != "" {
		req.Header.Set("traceparent", trace.Traceparent)
	}
	if trace.Tracestate != "" {
		req.Header.Set("tracestate", trace.Tracestate)
	}
	if trace.Baggage != "" {
		req.Header.Set("baggage", trace.Baggage)
	}
	for key, value := range c.headers {
		req.Header.Set(key, value)
	}
	if c.headerProvider != nil {
		dynamic, err := c.headerProvider(ctx)
		if err != nil {
			return nil, err
		}
		for key, value := range dynamic {
			req.Header.Set(key, value)
		}
	}
	for key, value := range extraHeaders {
		req.Header.Set(key, value)
	}
	return c.client.Do(req)
}
