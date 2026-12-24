package gateway

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/xiaou61/plugento/mcp-gateway/internal/config"
)

func newOpenAPISpecServer(t *testing.T) *httptest.Server {
	t.Helper()
	var specSrv *httptest.Server
	mux := http.NewServeMux()
	mux.HandleFunc("/openapi.json", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		spec := map[string]any{
			"openapi": "3.0.3",
			"info":    map[string]any{"title": "Demo", "version": "1.0.0"},
			"servers": []map[string]any{{"url": specSrv.URL}},
			"paths": map[string]any{
				"/items/{id}": map[string]any{
					"get": map[string]any{
						"operationId": "get_item",
						"summary":     "获取条目",
						"parameters": []map[string]any{
							{"name": "id", "in": "path", "required": true, "schema": map[string]any{"type": "string"}},
							{"name": "q", "in": "query", "schema": map[string]any{"type": "string"}},
							{"name": "Authorization", "in": "header", "schema": map[string]any{"type": "string"}},
						},
					},
				},
				"/items": map[string]any{
					"post": map[string]any{
						"operationId": "create_item",
						"summary":     "创建条目",
						"requestBody": map[string]any{
							"required": true,
							"content": map[string]any{
								"application/json": map[string]any{
									"schema": map[string]any{
										"type": "object",
										"properties": map[string]any{
											"name":  map[string]any{"type": "string"},
											"count": map[string]any{"type": "integer"},
										},
										"required": []string{"name"},
									},
								},
							},
						},
					},
				},
				"/admin/secret": map[string]any{
					"get": map[string]any{"description": "管理接口"},
				},
			},
		}
		_ = json.NewEncoder(w).Encode(spec)
	})
	mux.HandleFunc("/items/", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodGet {
			w.WriteHeader(http.StatusMethodNotAllowed)
			return
		}
		id := strings.TrimPrefix(r.URL.Path, "/items/")
		_ = json.NewEncoder(w).Encode(map[string]any{
			"id": id, "q": r.URL.Query().Get("q"), "key": r.Header.Get("X-Api-Key"),
			"auth": r.Header.Get("Authorization"),
		})
	})
	mux.HandleFunc("/items", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			w.WriteHeader(http.StatusMethodNotAllowed)
			return
		}
		var body map[string]any
		_ = json.NewDecoder(r.Body).Decode(&body)
		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(map[string]any{"created": body, "key": r.Header.Get("X-Api-Key")})
	})
	mux.HandleFunc("/admin/secret", func(w http.ResponseWriter, r *http.Request) {
		_, _ = w.Write([]byte("secret-ok"))
	})
	specSrv = httptest.NewServer(mux)
	t.Cleanup(specSrv.Close)
	return specSrv
}

func TestOpenAPISourceFlow(t *testing.T) {
	specSrv := newOpenAPISpecServer(t)
	env := newTestGatewayWithConfig(t, "", func(cfg *config.Config) {
		cfg.OpenAPIAllowPrivate = true
	})
	createStatus, createBody := env.request(t, http.MethodPost, "/admin/api/servers", "svc-token", map[string]any{
		"ref": "demo-openapi", "name": "Demo REST", "transport": "openapi",
		"url":           specSrv.URL + "/openapi.json",
		"secretHeaders": map[string]string{"X-Api-Key": "secret-123"},
	})
	if createStatus != http.StatusOK {
		t.Fatalf("create openapi server: %d %s", createStatus, string(createBody))
	}
	var created ServerView
	if err := json.Unmarshal(createBody, &created); err != nil {
		t.Fatalf("decode server view: %v", err)
	}
	if created.Transport != "openapi" || created.ToolCount != 0 {
		t.Fatalf("unexpected created server: %+v", created)
	}

	// 刷新解析文档：默认全部不暴露，写操作与 admin 路径标高风险
	refreshStatus, refreshBody := env.request(t, http.MethodPost, "/admin/api/servers/demo-openapi/refresh", "svc-token", nil)
	if refreshStatus != http.StatusOK {
		t.Fatalf("refresh: %d %s", refreshStatus, string(refreshBody))
	}
	toolsStatus, toolsBody := env.request(t, http.MethodGet, "/admin/api/servers/demo-openapi/tools", "svc-token", nil)
	if toolsStatus != http.StatusOK {
		t.Fatalf("tools: %d %s", toolsStatus, string(toolsBody))
	}
	var toolsResp struct {
		Tools      []map[string]any `json:"tools"`
		Operations []struct {
			Name        string `json:"name"`
			Method      string `json:"method"`
			Path        string `json:"path"`
			ReadOnly    bool   `json:"readOnly"`
			Destructive bool   `json:"destructive"`
			HighRisk    bool   `json:"highRisk"`
			Enabled     bool   `json:"enabled"`
		} `json:"operations"`
	}
	if err := json.Unmarshal(toolsBody, &toolsResp); err != nil {
		t.Fatalf("decode tools: %v", err)
	}
	if len(toolsResp.Operations) != 3 {
		t.Fatalf("expected 3 operations, got %d (%s)", len(toolsResp.Operations), string(toolsBody))
	}
	if len(toolsResp.Tools) != 0 {
		t.Fatalf("expected no exposed tools by default, got %d", len(toolsResp.Tools))
	}
	byName := map[string]int{}
	for i, op := range toolsResp.Operations {
		byName[op.Name] = i
		if op.Enabled {
			t.Fatalf("operation %s should be disabled by default", op.Name)
		}
	}
	getItem := toolsResp.Operations[byName["get_item"]]
	if !getItem.ReadOnly || getItem.Destructive || getItem.HighRisk || getItem.Method != "GET" {
		t.Fatalf("unexpected get_item flags: %+v", getItem)
	}
	createItem := toolsResp.Operations[byName["create_item"]]
	if createItem.ReadOnly || !createItem.Destructive || !createItem.HighRisk {
		t.Fatalf("unexpected create_item flags: %+v", createItem)
	}
	foundHighRiskAdmin := false
	for _, op := range toolsResp.Operations {
		if op.Path == "/admin/secret" {
			foundHighRiskAdmin = op.HighRisk
		}
	}
	if !foundHighRiskAdmin {
		t.Fatalf("admin path operation should be marked high risk")
	}

	// 未启用白名单前数据面调用被拒绝
	_, callDisabled := env.request(t, http.MethodPost, "/v1/mcp/tools/call", "svc-token", map[string]any{
		"serverRef": "demo-openapi", "tool": "get_item", "arguments": map[string]any{"id": "1"},
	})
	var disabledResp struct {
		IsError bool   `json:"isError"`
		Error   string `json:"error"`
	}
	_ = json.Unmarshal(callDisabled, &disabledResp)
	if !disabledResp.IsError || !strings.Contains(disabledResp.Error, "未启用") {
		t.Fatalf("expected disabled tool error, got %s", string(callDisabled))
	}

	// 勾选白名单
	setStatus, setBody := env.request(t, http.MethodPut, "/admin/api/servers/demo-openapi/tools", "svc-token",
		map[string]any{"tools": []string{"get_item", "create_item"}})
	if setStatus != http.StatusOK {
		t.Fatalf("set tools: %d %s", setStatus, string(setBody))
	}
	listStatus, listBody := env.request(t, http.MethodPost, "/v1/mcp/tools/list", "svc-token", map[string]any{
		"serverRef": "demo-openapi",
	})
	if listStatus != http.StatusOK {
		t.Fatalf("list tools: %d %s", listStatus, string(listBody))
	}
	var listResp struct {
		Tools []struct {
			Name        string          `json:"name"`
			InputSchema json.RawMessage `json:"inputSchema"`
			ReadOnly    bool            `json:"readOnly"`
		} `json:"tools"`
	}
	_ = json.Unmarshal(listBody, &listResp)
	if len(listResp.Tools) != 2 {
		t.Fatalf("expected 2 enabled tools, got %d (%s)", len(listResp.Tools), string(listBody))
	}
	for _, tool := range listResp.Tools {
		if tool.Name == "get_item" {
			if !tool.ReadOnly || !strings.Contains(string(tool.InputSchema), `"id"`) ||
				!strings.Contains(string(tool.InputSchema), `"q"`) || strings.Contains(string(tool.InputSchema), "Authorization") {
				t.Fatalf("unexpected get_item schema: %s", string(tool.InputSchema))
			}
		}
	}

	// 调用 GET：path/query 回填 + secretHeaders 注入
	callStatus, callBody := env.request(t, http.MethodPost, "/v1/mcp/tools/call", "svc-token", map[string]any{
		"serverRef": "demo-openapi", "tool": "get_item",
		"arguments": map[string]any{"id": "7", "q": "hello"},
	})
	if callStatus != http.StatusOK {
		t.Fatalf("call get_item: %d %s", callStatus, string(callBody))
	}
	var callResp struct {
		Content           string          `json:"content"`
		StructuredContent json.RawMessage `json:"structuredContent"`
		IsError           bool            `json:"isError"`
	}
	_ = json.Unmarshal(callBody, &callResp)
	if callResp.IsError || !strings.Contains(string(callResp.StructuredContent), `"q":"hello"`) ||
		!strings.Contains(string(callResp.StructuredContent), `"key":"secret-123"`) ||
		!strings.Contains(string(callResp.StructuredContent), `"id":"7"`) {
		t.Fatalf("unexpected get_item call result: %s", string(callBody))
	}

	// 调用 POST：JSON body 回填
	_, postBody := env.request(t, http.MethodPost, "/v1/mcp/tools/call", "svc-token", map[string]any{
		"serverRef": "demo-openapi", "tool": "create_item",
		"arguments": map[string]any{"name": "alpha", "count": 3},
	})
	if !strings.Contains(string(postBody), `\"name\":\"alpha\"`) || !strings.Contains(string(postBody), `\"count\":3`) {
		t.Fatalf("unexpected create_item call result: %s", string(postBody))
	}

	// 未勾选操作仍不可调用
	_, blockedBody := env.request(t, http.MethodPost, "/v1/mcp/tools/call", "svc-token", map[string]any{
		"serverRef": "demo-openapi", "tool": "get_admin_secret", "arguments": map[string]any{},
	})
	if !strings.Contains(string(blockedBody), `"isError":true`) {
		t.Fatalf("expected unexposed operation to be rejected: %s", string(blockedBody))
	}

	// 再次刷新保留白名单勾选
	env.request(t, http.MethodPost, "/admin/api/servers/demo-openapi/refresh", "svc-token", nil)
	_, refreshedTools := env.request(t, http.MethodGet, "/admin/api/servers/demo-openapi/tools", "svc-token", nil)
	var again struct {
		Tools []map[string]any `json:"tools"`
	}
	_ = json.Unmarshal(refreshedTools, &again)
	if len(again.Tools) != 2 {
		t.Fatalf("whitelist should be preserved after refresh, got %d tools", len(again.Tools))
	}
}

func TestOpenAPISSRFBlockedByDefault(t *testing.T) {
	env := newTestGatewayWithConfig(t, "", nil)
	status, body := env.request(t, http.MethodPost, "/admin/api/servers", "svc-token", map[string]any{
		"ref": "ssrf-openapi", "name": "Internal", "transport": "openapi",
		"url": "http://127.0.0.1:1/openapi.json",
	})
	if status != http.StatusOK {
		t.Fatalf("create should succeed before refresh: %d %s", status, string(body))
	}
	refreshStatus, refreshBody := env.request(t, http.MethodPost, "/admin/api/servers/ssrf-openapi/refresh",
		"svc-token", nil)
	if refreshStatus != http.StatusBadGateway {
		t.Fatalf("expected SSRF rejection 502, got %d %s", refreshStatus, string(refreshBody))
	}
	if !strings.Contains(string(refreshBody), "不允许访问内网") {
		t.Fatalf("expected SSRF error message, got %s", string(refreshBody))
	}
	// 允许列表可放行指定主机
	envAllowed := newTestGatewayWithConfig(t, "", func(cfg *config.Config) {
		cfg.OpenAPIAllowedHosts = []string{"127.0.0.1"}
	})
	specSrv := newOpenAPISpecServer(t)
	envAllowed.request(t, http.MethodPost, "/admin/api/servers", "svc-token", map[string]any{
		"ref": "allow-openapi", "name": "Allowed", "transport": "openapi",
		"url": specSrv.URL + "/openapi.json",
	})
	if status, body := envAllowed.request(t, http.MethodPost, "/admin/api/servers/allow-openapi/refresh",
		"svc-token", nil); status != http.StatusOK {
		t.Fatalf("allowlisted host should pass: %d %s", status, string(body))
	}
}
