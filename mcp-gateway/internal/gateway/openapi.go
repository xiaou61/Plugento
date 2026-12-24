package gateway

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"regexp"
	"sort"
	"strings"
	"time"

	"github.com/xiaou61/plugento/mcp-gateway/internal/domain"
	"github.com/xiaou61/plugento/mcp-gateway/internal/mcp"
	"github.com/xiaou61/plugento/mcp-gateway/internal/store"
)

var (
	openAPIMethodPath = regexp.MustCompile(`[^A-Za-z0-9_-]+`)
	openAPIHighRisk   = regexp.MustCompile(`(?i)(^|/)(admin|actuator|internal)(/|$)`)
)

func enabledOpenAPITools(config store.OpenAPIConfig) []domain.Tool {
	tools := make([]domain.Tool, 0)
	for _, op := range config.Operations {
		if op.Enabled {
			tools = append(tools, op.Tool)
		}
	}
	return tools
}

// validateOpenAPIURL 做 SSRF 基础防护：只允许 http/https，默认拒绝回环/内网/链路本地地址，可通过
// PLUGENTO_MCP_GATEWAY_OPENAPI_ALLOW_PRIVATE=true 或 PLUGENTO_MCP_GATEWAY_OPENAPI_ALLOWED_HOSTS 放行。
func (g *Gateway) validateOpenAPIURL(raw string) error {
	parsed, err := url.Parse(strings.TrimSpace(raw))
	if err != nil || parsed.Hostname() == "" || (parsed.Scheme != "http" && parsed.Scheme != "https") {
		return fmt.Errorf("OpenAPI 地址需为合法的 http(s) URL")
	}
	host := strings.ToLower(parsed.Hostname())
	if g.cfg.OpenAPIAllowPrivate || g.openAPIHostAllowed(host) {
		return nil
	}
	ips := make([]net.IP, 0, 2)
	if ip := net.ParseIP(host); ip != nil {
		ips = append(ips, ip)
	} else {
		resolved, lookupErr := net.LookupIP(host)
		if lookupErr != nil || len(resolved) == 0 {
			return fmt.Errorf("无法解析 OpenAPI 主机：%s", host)
		}
		ips = append(ips, resolved...)
	}
	for _, ip := range ips {
		if isBlockedIP(ip) {
			return fmt.Errorf("OpenAPI 目标地址不允许访问内网/回环/链路本地地址：%s", host)
		}
	}
	return nil
}

func (g *Gateway) openAPIHostAllowed(host string) bool {
	for _, allowed := range g.cfg.OpenAPIAllowedHosts {
		item := strings.ToLower(strings.TrimSpace(allowed))
		if item == "" {
			continue
		}
		if item == "*" || item == host {
			return true
		}
		if strings.HasPrefix(item, ".") && strings.HasSuffix(host, item) {
			return true
		}
		if strings.HasPrefix(item, "*.") && strings.HasSuffix(host, item[1:]) {
			return true
		}
	}
	return false
}

func isBlockedIP(ip net.IP) bool {
	if ip == nil {
		return true
	}
	return ip.IsLoopback() || ip.IsPrivate() || ip.IsLinkLocalUnicast() || ip.IsLinkLocalMulticast() ||
		ip.IsUnspecified() || ip.IsMulticast()
}

func (g *Gateway) openAPIHeaders(ctx context.Context, server domain.Server, workspaceID int64, extra map[string]string) (map[string]string, error) {
	headers := make(map[string]string)
	for key, value := range server.Headers {
		headers[key] = value
	}
	secretHeaders, err := g.decryptMap(server.SecretHeadersEnc)
	if err != nil {
		return nil, fmt.Errorf("解密 secretHeaders 失败：%w", err)
	}
	for key, value := range secretHeaders {
		headers[key] = value
	}
	if workspaceID > 0 {
		creds, err := g.store.GetWorkspaceCredentials(server.ID, workspaceID)
		if err == nil && creds.Found {
			override, derr := g.decryptMap(creds.SecretHeadersEnc)
			if derr != nil {
				return nil, fmt.Errorf("解密工作区 secretHeaders 失败：%w", derr)
			}
			for key, value := range override {
				headers[key] = value
			}
		}
	}
	if oauthCfg, secretEnc, hasOAuth, err := g.store.GetOAuth(server.ID); err == nil && hasOAuth {
		user := mcp.UserContextFrom(ctx)
		token, terr := g.oauthToken(ctx, server.ID, oauthCfg, secretEnc, user.UserID, user.UserToken)
		if terr != nil {
			return nil, fmt.Errorf("获取 OAuth/OBO 令牌失败：%w", terr)
		}
		headers["Authorization"] = "Bearer " + token
	}
	for key, value := range extra {
		headers[key] = value
	}
	return headers, nil
}

// refreshOpenAPI 拉取并解析 OpenAPI 文档，合并既有白名单勾选状态后落库；返回新的 operations。
func (g *Gateway) refreshOpenAPI(ctx context.Context, server domain.Server) ([]domain.OpenAPIOperation, error) {
	if err := g.validateOpenAPIURL(server.URL); err != nil {
		now := time.Now()
		_ = g.store.RecordServerError(server.ID, err.Error(), &now)
		return nil, err
	}
	previous, err := g.store.GetOpenAPI(server.ID)
	if err != nil {
		return nil, err
	}
	headers, err := g.openAPIHeaders(ctx, server, 0, map[string]string{"Accept": "application/json"})
	if err != nil {
		return nil, err
	}
	reqCtx, cancel := context.WithTimeout(ctx, g.requestTimeout(server))
	defer cancel()
	req, err := http.NewRequestWithContext(reqCtx, http.MethodGet, server.URL, nil)
	if err != nil {
		return nil, fmt.Errorf("构造 OpenAPI 文档请求失败：%w", err)
	}
	for key, value := range headers {
		req.Header.Set(key, value)
	}
	resp, err := g.httpCli.Do(req)
	if err != nil {
		now := time.Now()
		_ = g.store.RecordServerError(server.ID, err.Error(), &now)
		return nil, fmt.Errorf("拉取 OpenAPI 文档失败：%w", err)
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, 5*1024*1024))
	if err != nil {
		return nil, fmt.Errorf("读取 OpenAPI 文档失败：%w", err)
	}
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		message := fmt.Sprintf("拉取 OpenAPI 文档返回 HTTP %d", resp.StatusCode)
		now := time.Now()
		_ = g.store.RecordServerError(server.ID, message, &now)
		return nil, errors.New(message)
	}
	operations, defaultBase, err := parseOpenAPI(body, server.URL)
	if err != nil {
		now := time.Now()
		_ = g.store.RecordServerError(server.ID, err.Error(), &now)
		return nil, err
	}
	prevEnabled := map[string]bool{}
	for _, op := range previous.Operations {
		prevEnabled[op.Name] = op.Enabled
	}
	for i := range operations {
		// 默认全部不暴露；既有白名单按 operation 名保留
		operations[i].Enabled = prevEnabled[operations[i].Name]
	}
	baseURL := previous.BaseURL
	if baseURL == "" {
		baseURL = defaultBase
	}
	now := time.Now()
	if err := g.store.SaveOpenAPI(server.ID, store.OpenAPIConfig{
		BaseURL: baseURL, Operations: operations, UpdatedAt: now,
	}); err != nil {
		return nil, err
	}
	_ = g.store.SetServerTools(server.ID, enabledOpenAPITools(store.OpenAPIConfig{Operations: operations}), "", &now)
	return operations, nil
}

func parseOpenAPI(body []byte, specURL string) ([]domain.OpenAPIOperation, string, error) {
	var root map[string]json.RawMessage
	if err := json.Unmarshal(body, &root); err != nil {
		return nil, "", fmt.Errorf("OpenAPI 文档不是合法 JSON")
	}
	if _, isSwagger := root["swagger"]; isSwagger {
		return nil, "", fmt.Errorf("仅支持 OpenAPI 3 JSON 文档（不支持 Swagger 2）")
	}
	var version string
	if raw, ok := root["openapi"]; ok {
		_ = json.Unmarshal(raw, &version)
	}
	if !strings.HasPrefix(version, "3.") {
		return nil, "", fmt.Errorf("仅支持 OpenAPI 3 JSON 文档")
	}
	defaultBase := ""
	if raw, ok := root["servers"]; ok {
		var servers []struct {
			URL string `json:"url"`
		}
		if json.Unmarshal(raw, &servers) == nil && len(servers) > 0 && strings.TrimSpace(servers[0].URL) != "" {
			defaultBase = resolveBaseURL(specURL, servers[0].URL)
		}
	}
	var paths map[string]map[string]json.RawMessage
	if raw, ok := root["paths"]; ok {
		if err := json.Unmarshal(raw, &paths); err != nil {
			return nil, "", fmt.Errorf("OpenAPI paths 解析失败")
		}
	}
	keys := make([]string, 0, len(paths))
	for path := range paths {
		keys = append(keys, path)
	}
	sort.Strings(keys)
	usedNames := map[string]int{}
	operations := make([]domain.OpenAPIOperation, 0)
	for _, path := range keys {
		pathItem := paths[path]
		pathParams := parseOpenAPIParams(pathItem["parameters"])
		for _, method := range []string{"get", "head", "post", "put", "patch", "delete"} {
			rawOp, ok := pathItem[method]
			if !ok {
				continue
			}
			var op struct {
				OperationID string          `json:"operationId"`
				Summary     string          `json:"summary"`
				Description string          `json:"description"`
				Parameters  json.RawMessage `json:"parameters"`
				RequestBody json.RawMessage `json:"requestBody"`
			}
			if err := json.Unmarshal(rawOp, &op); err != nil {
				continue
			}
			name := buildOperationName(op.OperationID, method, path, usedNames)
			upperMethod := strings.ToUpper(method)
			description := strings.TrimSpace(strings.TrimSpace(op.Summary) + "\n" + strings.TrimSpace(op.Description))
			if description == "" {
				description = upperMethod + " " + path
			}
			params := mergeParams(pathParams, parseOpenAPIParams(op.Parameters))
			domainParams := make([]domain.OpenAPIParameter, 0, len(params))
			for _, param := range params {
				domainParams = append(domainParams, domain.OpenAPIParameter{
					Name: param.Name, In: param.In, Required: param.Required,
				})
			}
			readOnly := upperMethod == "GET" || upperMethod == "HEAD"
			tool, hasBody, bodyParam := buildOpenAPITool(name, description, upperMethod, path, params, op.RequestBody, readOnly)
			operations = append(operations, domain.OpenAPIOperation{
				Name:        name,
				Method:      upperMethod,
				Path:        path,
				Description: description,
				ReadOnly:    readOnly,
				Destructive: !readOnly,
				HighRisk:    !readOnly || openAPIHighRisk.MatchString(path),
				Enabled:     false,
				HasBody:     hasBody,
				BodyParam:   bodyParam,
				Parameters:  domainParams,
				Tool:        tool,
			})
		}
	}
	if len(operations) == 0 {
		return nil, "", fmt.Errorf("OpenAPI 文档中未解析到可用操作（仅支持 JSON 请求体与 path/query/header 参数）")
	}
	return operations, defaultBase, nil
}

func resolveBaseURL(specURL, base string) string {
	base = strings.TrimSpace(base)
	if strings.HasPrefix(base, "http://") || strings.HasPrefix(base, "https://") {
		return strings.TrimRight(base, "/")
	}
	parsedSpec, err := url.Parse(specURL)
	if err != nil {
		return base
	}
	ref, err := url.Parse(base)
	if err != nil {
		return base
	}
	return strings.TrimRight(parsedSpec.ResolveReference(ref).String(), "/")
}

func buildOperationName(operationID, method, path string, used map[string]int) string {
	name := strings.TrimSpace(operationID)
	if name == "" {
		name = method + "_" + strings.NewReplacer("/", "_", "{", "", "}", "", ".", "_").Replace(strings.Trim(path, "/"))
		if name == method+"_" {
			name = method + "_root"
		}
	}
	name = openAPIMethodPath.ReplaceAllString(name, "_")
	name = strings.Trim(name, "_")
	if name == "" {
		name = method + "_op"
	}
	if len(name) > 60 {
		name = name[:60]
	}
	candidate := name
	if count, exists := used[name]; exists {
		count++
		used[name] = count
		candidate = fmt.Sprintf("%s_%d", name, count)
	} else {
		used[name] = 1
	}
	return candidate
}

type openAPIParam struct {
	Name        string
	In          string
	Required    bool
	Description string
	Schema      json.RawMessage
}

func parseOpenAPIParams(raw json.RawMessage) []openAPIParam {
	if len(raw) == 0 {
		return nil
	}
	var list []struct {
		Name        string          `json:"name"`
		In          string          `json:"in"`
		Required    bool            `json:"required"`
		Description string          `json:"description"`
		Schema      json.RawMessage `json:"schema"`
	}
	if err := json.Unmarshal(raw, &list); err != nil {
		return nil
	}
	out := make([]openAPIParam, 0, len(list))
	for _, item := range list {
		in := strings.ToLower(strings.TrimSpace(item.In))
		name := strings.TrimSpace(item.Name)
		if name == "" {
			continue
		}
		if in == "header" && (strings.EqualFold(name, "Authorization") || strings.EqualFold(name, "Cookie")) {
			continue // 鉴权头由网关注入，不暴露给模型
		}
		if in != "path" && in != "query" && in != "header" {
			continue
		}
		out = append(out, openAPIParam{Name: name, In: in, Required: item.Required || in == "path",
			Description: item.Description, Schema: item.Schema})
	}
	return out
}

func mergeParams(base, override []openAPIParam) []openAPIParam {
	out := make([]openAPIParam, 0, len(base)+len(override))
	index := map[string]int{}
	add := func(p openAPIParam) {
		key := p.In + ":" + p.Name
		if at, ok := index[key]; ok {
			out[at] = p
			return
		}
		index[key] = len(out)
		out = append(out, p)
	}
	for _, p := range base {
		add(p)
	}
	for _, p := range override {
		add(p)
	}
	return out
}

func buildOpenAPITool(name, description, method, path string, params []openAPIParam, requestBody json.RawMessage,
	readOnly bool) (domain.Tool, bool, string) {
	properties := map[string]any{}
	required := make([]string, 0)
	for _, p := range params {
		prop := map[string]any{}
		if len(p.Schema) > 0 {
			_ = json.Unmarshal(p.Schema, &prop)
			if prop == nil {
				prop = map[string]any{}
			}
		}
		if _, hasType := prop["type"]; !hasType {
			if _, hasAny := prop["anyOf"]; !hasAny {
				prop["type"] = "string"
			}
		}
		if p.Description != "" {
			if _, exists := prop["description"]; !exists {
				prop["description"] = p.Description
			}
		}
		properties[p.Name] = prop
		if p.Required {
			required = append(required, p.Name)
		}
	}
	hasBody := false
	bodyParam := ""
	if len(requestBody) > 0 && strings.TrimSpace(string(requestBody)) != "null" {
		var body struct {
			Required bool `json:"required"`
			Content  map[string]struct {
				Schema json.RawMessage `json:"schema"`
			} `json:"content"`
		}
		if json.Unmarshal(requestBody, &body) == nil {
			if media, ok := body.Content["application/json"]; ok && len(media.Schema) > 0 {
				var schema map[string]any
				if json.Unmarshal(media.Schema, &schema) == nil && schema != nil {
					hasBody = true
					if props, ok := schema["properties"].(map[string]any); ok {
						for key, value := range props {
							if _, exists := properties[key]; !exists {
								properties[key] = value
							}
						}
						if req, ok := schema["required"].([]any); ok {
							for _, item := range req {
								if nameText, ok := item.(string); ok {
									required = appendUnique(required, nameText)
								}
							}
						}
					} else {
						bodyParam = "body"
						if _, exists := properties[bodyParam]; exists {
							bodyParam = "body_2"
						}
						properties[bodyParam] = schema
						if body.Required {
							required = appendUnique(required, bodyParam)
						}
					}
				}
			}
		}
	}
	schema := map[string]any{"type": "object", "properties": properties}
	if len(required) > 0 {
		schema["required"] = required
	}
	schemaRaw, _ := json.Marshal(schema)
	return domain.Tool{
		Name:        name,
		Description: description,
		InputSchema: schemaRaw,
		ReadOnly:    readOnly,
		Destructive: !readOnly,
	}, hasBody, bodyParam
}

func appendUnique(list []string, value string) []string {
	for _, item := range list {
		if item == value {
			return list
		}
	}
	return append(list, value)
}

// openAPITools 返回白名单内已启用的操作工具；首次尚未拉取文档时按配置地址尝试刷新一次。
func (g *Gateway) openAPITools(ctx context.Context, server domain.Server) ([]domain.Tool, error) {
	config, err := g.store.GetOpenAPI(server.ID)
	if err != nil {
		return nil, err
	}
	if len(config.Operations) == 0 && strings.TrimSpace(server.URL) != "" {
		if _, err := g.refreshOpenAPI(ctx, server); err != nil {
			return nil, err
		}
		config, err = g.store.GetOpenAPI(server.ID)
		if err != nil {
			return nil, err
		}
	}
	return enabledOpenAPITools(config), nil
}

// callOpenAPI 按白名单与 operation 参数位置回填 HTTP 请求（path/query/header/JSON body），鉴权仅由网关注入。
func (g *Gateway) callOpenAPI(ctx context.Context, server domain.Server, workspaceID int64, toolName string,
	arguments json.RawMessage) (mcp.CallResult, error) {
	config, err := g.store.GetOpenAPI(server.ID)
	if err != nil {
		return mcp.CallResult{}, err
	}
	if len(config.Operations) == 0 && strings.TrimSpace(server.URL) != "" {
		if _, err := g.refreshOpenAPI(ctx, server); err == nil {
			config, _ = g.store.GetOpenAPI(server.ID)
		}
	}
	var operation *domain.OpenAPIOperation
	for i := range config.Operations {
		if config.Operations[i].Name == toolName {
			operation = &config.Operations[i]
			break
		}
	}
	if operation == nil || !operation.Enabled {
		return mcp.CallResult{}, fmt.Errorf("工具未启用或不存在：%s", toolName)
	}
	baseURL := strings.TrimRight(config.BaseURL, "/")
	if baseURL == "" {
		parsedSpec, err := url.Parse(server.URL)
		if err != nil {
			return mcp.CallResult{}, fmt.Errorf("OpenAPI baseUrl 未配置")
		}
		baseURL = parsedSpec.Scheme + "://" + parsedSpec.Host
	}
	if err := g.validateOpenAPIURL(baseURL); err != nil {
		return mcp.CallResult{}, err
	}
	args := map[string]json.RawMessage{}
	if len(arguments) > 0 && strings.TrimSpace(string(arguments)) != "null" {
		if err := json.Unmarshal(arguments, &args); err != nil {
			return mcp.CallResult{}, fmt.Errorf("工具参数不是合法 JSON 对象")
		}
	}
	pathValue := operation.Path
	query := url.Values{}
	extraHeaders := map[string]string{}
	for _, param := range operation.Parameters {
		raw, ok := args[param.Name]
		if !ok || len(raw) == 0 || strings.TrimSpace(string(raw)) == "null" {
			if param.Required {
				return mcp.CallResult{}, fmt.Errorf("缺少必填参数：%s", param.Name)
			}
			continue
		}
		value := rawToString(raw)
		switch param.In {
		case "path":
			pathValue = strings.ReplaceAll(pathValue, "{"+param.Name+"}", url.PathEscape(value))
		case "query":
			query.Add(param.Name, value)
		case "header":
			extraHeaders[param.Name] = value
		}
		delete(args, param.Name)
	}
	var body []byte
	if operation.HasBody {
		if operation.BodyParam != "" {
			if raw, ok := args[operation.BodyParam]; ok {
				body = append([]byte{}, raw...)
			}
		} else if len(args) > 0 {
			body, _ = json.Marshal(args)
		}
	}
	target := baseURL + "/" + strings.TrimLeft(pathValue, "/")
	if encoded := query.Encode(); encoded != "" {
		target += "?" + encoded
	}
	headers, err := g.openAPIHeaders(ctx, server, workspaceID, extraHeaders)
	if err != nil {
		return mcp.CallResult{}, err
	}
	var bodyReader io.Reader
	if len(body) > 0 {
		bodyReader = bytes.NewReader(body)
	}
	req, err := http.NewRequestWithContext(ctx, operation.Method, target, bodyReader)
	if err != nil {
		return mcp.CallResult{}, fmt.Errorf("构造请求失败：%w", err)
	}
	for key, value := range headers {
		req.Header.Set(key, value)
	}
	if len(body) > 0 && req.Header.Get("Content-Type") == "" {
		req.Header.Set("Content-Type", "application/json")
	}
	resp, err := g.httpCli.Do(req)
	if err != nil {
		return mcp.CallResult{}, fmt.Errorf("调用 OpenAPI 接口失败：%w", err)
	}
	defer resp.Body.Close()
	rawBody, err := io.ReadAll(io.LimitReader(resp.Body, 2*1024*1024))
	if err != nil {
		return mcp.CallResult{}, fmt.Errorf("读取 OpenAPI 响应失败：%w", err)
	}
	text := strings.TrimSpace(string(rawBody))
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return mcp.CallResult{
			Content: fmt.Sprintf("HTTP %d: %s", resp.StatusCode, truncateText(text, 2000)),
			IsError: true,
		}, nil
	}
	var structured json.RawMessage
	if len(text) > 0 && json.Valid([]byte(text)) && len(text) <= 200*1024 {
		structured = json.RawMessage(text)
	}
	content := truncateText(text, 4000)
	if content == "" {
		content = fmt.Sprintf("HTTP %d（无响应体）", resp.StatusCode)
	}
	return mcp.CallResult{Content: content, StructuredContent: structured}, nil
}

func rawToString(raw json.RawMessage) string {
	var asString string
	if json.Unmarshal(raw, &asString) == nil {
		return asString
	}
	var generic any
	if json.Unmarshal(raw, &generic) == nil {
		encoded, _ := json.Marshal(generic)
		return string(encoded)
	}
	return strings.Trim(strings.TrimSpace(string(raw)), `"`)
}
