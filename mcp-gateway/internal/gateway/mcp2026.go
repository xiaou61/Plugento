package gateway

import (
	"context"
	"encoding/json"
	"errors"
	"log"
	"net/http"
	"strings"
	"time"

	"github.com/xiaou61/plugento/mcp-gateway/internal/domain"
	"github.com/xiaou61/plugento/mcp-gateway/internal/mcp"
	"github.com/xiaou61/plugento/mcp-gateway/internal/store"
)

// maybeListenToolsChanged 在 2026-07-28 现代 Server 声明 tools.listChanged 时打开 subscriptions/listen 长连接，
// 收到 notifications/tools/list_changed 后广播事件并刷新工具缓存。调用方需持有 mc.mu。
func (g *Gateway) maybeListenToolsChanged(server domain.Server, mc *managedClient) {
	if mc.listenStarted || mc.client.ProtocolVersion() != mcp.ProtocolModern {
		return
	}
	discoverCtx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	discover, err := mc.client.Discover(discoverCtx)
	cancel()
	if err != nil || !discover.ToolsListChanged() {
		return
	}
	listenCtx, listenCancel := context.WithCancel(context.Background())
	mc.listenStarted = true
	mc.listenCancel = listenCancel
	serverRef, serverName := server.Ref, server.Name
	client := mc.client
	go func() {
		listenErr := client.Listen(listenCtx, mcp.SubscriptionFilter{ToolsListChanged: true}, func(method string, _ json.RawMessage) {
			if method != "notifications/tools/list_changed" {
				return
			}
			g.publish("tools.changed", map[string]any{"serverRef": serverRef, "serverName": serverName})
			go func() {
				refreshCtx, refreshCancel := context.WithTimeout(context.Background(), g.requestTimeout(server))
				defer refreshCancel()
				_, _ = g.fetchTools(refreshCtx, server, 0)
			}()
		})
		if listenErr != nil && listenCtx.Err() == nil {
			log.Printf("[mcp-gateway] Server %s 的 subscriptions/listen 中断：%v", serverRef, listenErr)
		}
	}()
}

type discoverRequest struct {
	WorkspaceID int64  `json:"workspaceId"`
	ServerRef   string `json:"serverRef"`
	UserID      int64  `json:"userId"`
	UserToken   string `json:"userToken"`
	Traceparent string `json:"traceparent"`
	Tracestate  string `json:"tracestate"`
	Baggage     string `json:"baggage"`
}

type discoverResponse struct {
	ServerRef         string              `json:"serverRef"`
	ProtocolVersion   string              `json:"protocolVersion"`
	SupportedVersions []string            `json:"supportedVersions"`
	Capabilities      json.RawMessage     `json:"capabilities,omitempty"`
	ServerInfo        *mcp.Implementation `json:"serverInfo,omitempty"`
	Instructions      string              `json:"instructions,omitempty"`
	TTLMs             *int64              `json:"ttlMs,omitempty"`
	CacheScope        string              `json:"cacheScope,omitempty"`
}

// handleDiscover 代理 MCP 2026-07-28 的 server/discover：返回协议版本、能力与身份（旧版 Server 合成 initialize 结果）。
func (g *Gateway) handleDiscover(w http.ResponseWriter, r *http.Request) {
	var req discoverRequest
	if err := decodeBody(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "请求体格式错误："+err.Error())
		return
	}
	req.ServerRef = strings.TrimSpace(req.ServerRef)
	if req.ServerRef == "" {
		writeError(w, http.StatusBadRequest, "serverRef 不能为空")
		return
	}
	server, err := g.store.GetServerByRef(req.ServerRef)
	if err != nil {
		if errors.Is(err, store.ErrNotFound) {
			writeError(w, http.StatusNotFound, "MCP Server 不存在："+req.ServerRef)
			return
		}
		writeError(w, http.StatusInternalServerError, err.Error())
		return
	}
	if !server.Enabled {
		writeError(w, http.StatusConflict, "MCP Server 已停用："+server.Ref)
		return
	}
	if server.Transport == domain.TransportOpenAPI {
		writeError(w, http.StatusBadRequest, "OpenAPI 源不支持 MCP server/discover")
		return
	}
	mc, err := g.clientFor(server, req.WorkspaceID)
	if err != nil {
		writeError(w, http.StatusBadGateway, err.Error())
		return
	}
	ctx, cancel := context.WithTimeout(withTrace(mcp.WithUserContext(r.Context(),
		mcp.UserContext{UserID: req.UserID, UserToken: req.UserToken}),
		req.Traceparent, req.Tracestate, req.Baggage), g.requestTimeout(server))
	defer cancel()
	mc.mu.Lock()
	discover, err := mc.client.Discover(ctx)
	version := mc.client.ProtocolVersion()
	mc.mu.Unlock()
	if err != nil {
		g.recordFailure(server.ID, err.Error())
		writeError(w, http.StatusBadGateway, err.Error())
		return
	}
	g.recordSuccess(server.ID)
	writeJSON(w, http.StatusOK, discoverResponse{
		ServerRef: server.Ref, ProtocolVersion: version, SupportedVersions: discover.SupportedVersions,
		Capabilities: discover.Capabilities, ServerInfo: discover.ServerInfo,
		Instructions: discover.Instructions, TTLMs: discover.TTLMs, CacheScope: discover.CacheScope,
	})
}

type taskRequest struct {
	WorkspaceID    int64           `json:"workspaceId"`
	ServerRef      string          `json:"serverRef"`
	TaskID         string          `json:"taskId"`
	Tool           string          `json:"tool"`
	SessionID      string          `json:"sessionId"`
	RunID          string          `json:"runId"`
	ToolCallID     string          `json:"toolCallId"`
	InputResponses json.RawMessage `json:"inputResponses,omitempty"`
	UserID         int64           `json:"userId"`
	UserToken      string          `json:"userToken"`
	Traceparent    string          `json:"traceparent"`
	Tracestate     string          `json:"tracestate"`
	Baggage        string          `json:"baggage"`
}

type taskResponse struct {
	TaskID            string          `json:"taskId"`
	Status            string          `json:"status"`
	StatusMessage     string          `json:"statusMessage,omitempty"`
	CreatedAt         string          `json:"createdAt,omitempty"`
	LastUpdatedAt     string          `json:"lastUpdatedAt,omitempty"`
	TTLMs             *int64          `json:"ttlMs,omitempty"`
	PollIntervalMs    *int64          `json:"pollIntervalMs,omitempty"`
	InputRequests     json.RawMessage `json:"inputRequests,omitempty"`
	Result            json.RawMessage `json:"result,omitempty"`
	Error             json.RawMessage `json:"error,omitempty"`
	ResultType        string          `json:"resultType"`
	Content           string          `json:"content,omitempty"`
	StructuredContent json.RawMessage `json:"structuredContent,omitempty"`
	Artifacts         []artifactRef   `json:"artifacts,omitempty"`
	IsError           bool            `json:"isError,omitempty"`
	ProtocolVersion   string          `json:"protocolVersion,omitempty"`
}

func (g *Gateway) lookupTaskServer(w http.ResponseWriter, req taskRequest) (domain.Server, bool) {
	if strings.TrimSpace(req.ServerRef) == "" || strings.TrimSpace(req.TaskID) == "" {
		writeError(w, http.StatusBadRequest, "serverRef 与 taskId 不能为空")
		return domain.Server{}, false
	}
	server, err := g.store.GetServerByRef(strings.TrimSpace(req.ServerRef))
	if err != nil {
		if errors.Is(err, store.ErrNotFound) {
			writeError(w, http.StatusNotFound, "MCP Server 不存在："+req.ServerRef)
			return domain.Server{}, false
		}
		writeError(w, http.StatusInternalServerError, err.Error())
		return domain.Server{}, false
	}
	if !server.Enabled {
		writeError(w, http.StatusConflict, "MCP Server 已停用："+server.Ref)
		return domain.Server{}, false
	}
	if server.Transport == domain.TransportOpenAPI {
		writeError(w, http.StatusBadRequest, "OpenAPI 源不支持 MCP tasks 扩展")
		return domain.Server{}, false
	}
	return server, true
}

// handleTaskGet 代理 Tasks 官方扩展（io.modelcontextprotocol/tasks）的 tasks/get 轮询；任务完成后归一化结果并上传产物。
func (g *Gateway) handleTaskGet(w http.ResponseWriter, r *http.Request) {
	var req taskRequest
	if err := decodeBody(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "请求体格式错误："+err.Error())
		return
	}
	server, ok := g.lookupTaskServer(w, req)
	if !ok {
		return
	}
	mc, err := g.clientFor(server, req.WorkspaceID)
	if err != nil {
		writeError(w, http.StatusBadGateway, err.Error())
		return
	}
	ctx, cancel := context.WithTimeout(withTrace(mcp.WithUserContext(r.Context(),
		mcp.UserContext{UserID: req.UserID, UserToken: req.UserToken}),
		req.Traceparent, req.Tracestate, req.Baggage), g.requestTimeout(server))
	defer cancel()
	mc.mu.Lock()
	state, err := mc.client.GetTask(ctx, strings.TrimSpace(req.TaskID))
	version := mc.client.ProtocolVersion()
	mc.mu.Unlock()
	if err != nil {
		g.recordFailure(server.ID, err.Error())
		writeError(w, http.StatusBadGateway, err.Error())
		return
	}
	g.recordSuccess(server.ID)
	resp := taskResponse{
		TaskID: state.TaskID, Status: state.Status, StatusMessage: state.StatusMessage,
		CreatedAt: state.CreatedAt, LastUpdatedAt: state.LastUpdatedAt, TTLMs: state.TTLMs,
		PollIntervalMs: state.PollIntervalMs, InputRequests: state.InputRequests,
		Result: state.Result, Error: state.Error, ResultType: mcp.ResultTypeComplete,
		ProtocolVersion: version,
	}
	if resp.TaskID == "" {
		resp.TaskID = strings.TrimSpace(req.TaskID)
	}
	if state.Status == "completed" && len(state.Result) > 0 {
		if parsed, parseErr := mcp.ParseCallResult(state.Result); parseErr == nil && parsed.ResultType == mcp.ResultTypeComplete {
			resp.Content = parsed.Content
			resp.IsError = parsed.IsError
			structured := parsed.StructuredContent
			if len(structured) > 0 {
				refs, rewritten, uploadErr := g.uploadArtifacts(ctx, server, callRequest{
					WorkspaceID: req.WorkspaceID, SessionID: req.SessionID, RunID: req.RunID,
					ToolCallID: req.ToolCallID, ServerRef: server.Ref, Tool: req.Tool,
				}, structured)
				if uploadErr != nil {
					writeError(w, http.StatusBadGateway, "产物上传失败："+uploadErr.Error())
					return
				}
				if refs != nil {
					resp.Artifacts = refs
					structured = rewritten
				}
			}
			resp.StructuredContent = structured
		}
	}
	writeJSON(w, http.StatusOK, resp)
}

// handleTaskUpdate 代理 tasks/update：把客户端对 inputRequests 的 inputResponses 回填给 Server。
func (g *Gateway) handleTaskUpdate(w http.ResponseWriter, r *http.Request) {
	var req taskRequest
	if err := decodeBody(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "请求体格式错误："+err.Error())
		return
	}
	server, ok := g.lookupTaskServer(w, req)
	if !ok {
		return
	}
	mc, err := g.clientFor(server, req.WorkspaceID)
	if err != nil {
		writeError(w, http.StatusBadGateway, err.Error())
		return
	}
	ctx, cancel := context.WithTimeout(withTrace(mcp.WithUserContext(r.Context(),
		mcp.UserContext{UserID: req.UserID, UserToken: req.UserToken}),
		req.Traceparent, req.Tracestate, req.Baggage), g.requestTimeout(server))
	defer cancel()
	mc.mu.Lock()
	err = mc.client.UpdateTask(ctx, strings.TrimSpace(req.TaskID), req.InputResponses)
	mc.mu.Unlock()
	if err != nil {
		g.recordFailure(server.ID, err.Error())
		writeError(w, http.StatusBadGateway, err.Error())
		return
	}
	g.recordSuccess(server.ID)
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "resultType": mcp.ResultTypeComplete})
}

// handleTaskCancel 代理 tasks/cancel（协作式取消）。写入操作：由管理端代理审计；数据面同样记录日志便于追溯。
func (g *Gateway) handleTaskCancel(w http.ResponseWriter, r *http.Request) {
	var req taskRequest
	if err := decodeBody(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "请求体格式错误："+err.Error())
		return
	}
	server, ok := g.lookupTaskServer(w, req)
	if !ok {
		return
	}
	mc, err := g.clientFor(server, req.WorkspaceID)
	if err != nil {
		writeError(w, http.StatusBadGateway, err.Error())
		return
	}
	ctx, cancel := context.WithTimeout(withTrace(mcp.WithUserContext(r.Context(),
		mcp.UserContext{UserID: req.UserID, UserToken: req.UserToken}),
		req.Traceparent, req.Tracestate, req.Baggage), g.requestTimeout(server))
	defer cancel()
	mc.mu.Lock()
	err = mc.client.CancelTask(ctx, strings.TrimSpace(req.TaskID))
	mc.mu.Unlock()
	if err != nil {
		g.recordFailure(server.ID, err.Error())
		writeError(w, http.StatusBadGateway, err.Error())
		return
	}
	g.recordSuccess(server.ID)
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "resultType": mcp.ResultTypeComplete})
}
