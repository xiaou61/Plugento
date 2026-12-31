package gateway

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"github.com/xiaou61/plugento/gateway/internal/config"
	"github.com/xiaou61/plugento/gateway/internal/crypto"
	"github.com/xiaou61/plugento/gateway/internal/hub"
	"github.com/xiaou61/plugento/gateway/internal/store"
)

func cacheTestPayload(content string) map[string]any {
	return map[string]any{
		"model": "cache-model",
		"messages": []any{
			map[string]any{"role": "user", "content": content},
		},
	}
}

func TestResponseCacheKeyEligibility(t *testing.T) {
	base := map[string]any{
		"model": "m",
		"messages": []any{
			map[string]any{"role": "user", "content": "hello   world\n"},
		},
	}
	key, ok := responseCacheKey("1", "/v1/chat/completions", base, false)
	if !ok || key == "" {
		t.Fatalf("expected eligible payload, got ok=%v key=%q", ok, key)
	}
	if _, ok := responseCacheKey("", "/v1/chat/completions", base, false); ok {
		t.Fatal("missing tenant must not be cacheable")
	}
	if _, ok := responseCacheKey("1", "/v1/chat/completions", map[string]any{
		"model": "m", "messages": base["messages"], "stream": true,
	}, false); ok {
		t.Fatal("stream request must not be cacheable")
	}
	if _, ok := responseCacheKey("1", "/v1/chat/completions", map[string]any{
		"model": "m", "messages": base["messages"], "tools": []any{map[string]any{"type": "function"}},
	}, false); ok {
		t.Fatal("request with tools must not be cacheable")
	}
	if _, ok := responseCacheKey("1", "/v1/chat/completions", map[string]any{
		"model": "m", "messages": base["messages"], "temperature": 0.7,
	}, false); ok {
		t.Fatal("non-zero temperature must not be cacheable")
	}
	if _, ok := responseCacheKey("1", "/v1/chat/completions", map[string]any{
		"model": "m", "messages": base["messages"], "temperature": 0,
	}, false); !ok {
		t.Fatal("temperature=0 should stay cacheable")
	}
	if _, ok := responseCacheKey("1", "/v1/chat/completions", map[string]any{
		"model": "m", "messages": base["messages"], "top_p": 0.8,
	}, false); ok {
		t.Fatal("top_p != 1 must not be cacheable")
	}
	if _, ok := responseCacheKey("1", "/v1/chat/completions", map[string]any{
		"model": "m", "messages": base["messages"], "n": 2,
	}, false); ok {
		t.Fatal("n>1 must not be cacheable")
	}

	// 租户隔离：不同 tenant / path / model 生成不同键
	otherTenant, _ := responseCacheKey("2", "/v1/chat/completions", base, false)
	if otherTenant == key {
		t.Fatal("different tenants must get different cache keys")
	}
	otherPath, _ := responseCacheKey("1", "/v1/responses", base, false)
	if otherPath == key {
		t.Fatal("different paths must get different cache keys")
	}
	otherModel, _ := responseCacheKey("1", "/v1/chat/completions", map[string]any{
		"model": "other", "messages": base["messages"],
	}, false)
	if otherModel == key {
		t.Fatal("different models must get different cache keys")
	}

	// 语义规范化：仅空白不同的消息命中同一键；exact 模式不归一化
	sameExact, _ := responseCacheKey("1", "/v1/chat/completions", map[string]any{
		"model": "m", "messages": []any{map[string]any{"role": "user", "content": "hello   world\n"}},
	}, false)
	if sameExact != key {
		t.Fatal("identical payloads must produce same key")
	}
	spaced, _ := responseCacheKey("1", "/v1/chat/completions", map[string]any{
		"model": "m", "messages": []any{map[string]any{"role": "user", "content": "  hello world "}},
	}, false)
	if spaced == key {
		t.Fatal("exact mode must not normalize whitespace")
	}
	semanticA, _ := responseCacheKey("1", "/v1/chat/completions", base, true)
	semanticB, _ := responseCacheKey("1", "/v1/chat/completions", map[string]any{
		"model": "m", "user": "volatile",
		"messages": []any{map[string]any{"role": "user", "content": "  hello world "}},
	}, true)
	if semanticA != semanticB {
		t.Fatal("semantic mode should normalize whitespace and drop volatile fields")
	}
}

func TestResponseCacheLRUAndTTL(t *testing.T) {
	cache := newResponseCache(2, 30*time.Millisecond)
	cache.Put("a", responseCacheEntry{Body: []byte("A")})
	cache.Put("b", responseCacheEntry{Body: []byte("B")})
	if _, ok := cache.Get("a"); !ok {
		t.Fatal("expected hit for a")
	}
	cache.Put("c", responseCacheEntry{Body: []byte("C")})
	if _, ok := cache.Get("b"); ok {
		t.Fatal("least recently used b should be evicted")
	}
	if _, ok := cache.Get("a"); !ok {
		t.Fatal("recently accessed a should remain")
	}
	stats := cache.Stats()
	if stats["evictions"].(uint64) != 1 {
		t.Fatalf("expected 1 eviction, got %v", stats["evictions"])
	}
	if stats["hits"].(uint64) != 2 || stats["misses"].(uint64) != 1 {
		t.Fatalf("unexpected hit/miss stats: %v", stats)
	}
	time.Sleep(50 * time.Millisecond)
	if _, ok := cache.Get("a"); ok {
		t.Fatal("expired entry should be a miss")
	}
	if stats := cache.Stats(); stats["expired"].(uint64) != 1 || stats["entries"].(int) != 1 {
		t.Fatalf("expected expired entry cleanup, got %v", stats)
	}
	cache.Clear()
	if cache.Stats()["entries"].(int) != 0 {
		t.Fatalf("clear should empty cache: %v", cache.Stats())
	}
}

func newCacheTestEnv(t *testing.T, ttlSeconds, maxEntries int, semantic bool) *testEnv {
	t.Helper()
	cfg := config.Config{
		DBPath:                  filepath.Join(t.TempDir(), "gateway.db"),
		SecretKey:               "test-secret-key",
		AdminToken:              "test-admin",
		ResponseCacheTTLSeconds: ttlSeconds,
		ResponseCacheMaxEntries: maxEntries,
		ResponseCacheSemantic:   semantic,
	}
	box, err := crypto.NewBox(cfg.SecretKey)
	if err != nil {
		t.Fatal(err)
	}
	st, err := store.Open(cfg.DBPath)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = st.Close() })
	gw, err := New(cfg, st, box, hub.New())
	if err != nil {
		t.Fatal(err)
	}
	ts := httptest.NewServer(gw.Handler())
	t.Cleanup(ts.Close)
	return &testEnv{gw: gw, st: st, server: ts, token: cfg.AdminToken}
}

func (e *testEnv) createClientKey(t *testing.T, name string, models []string) string {
	t.Helper()
	status, raw := e.admin(t, http.MethodPost, "/admin/api/client-keys", map[string]any{
		"name": name, "allowedModels": models, "enabled": true,
	})
	if status != 200 {
		t.Fatalf("create client key: %d %s", status, raw)
	}
	var out map[string]any
	_ = json.Unmarshal(raw, &out)
	plain, _ := out["key"].(string)
	if plain == "" {
		t.Fatalf("missing plain key: %s", raw)
	}
	return plain
}

func TestGatewayResponseCacheTenantIsolation(t *testing.T) {
	env := newCacheTestEnv(t, 60, 16, false)
	var upstreamCalls atomic.Int32
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		upstreamCalls.Add(1)
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"id":"chatcmpl-1","choices":[{"message":{"role":"assistant","content":"ok"}}],"usage":{"prompt_tokens":10,"completion_tokens":5}}`))
	}))
	defer upstream.Close()
	pid := env.addProvider(t, "cache-upstream", upstream.URL, "upstream-key")
	env.addModel(t, "cache-model", []map[string]any{
		{"providerId": pid, "upstreamModel": "up-model", "priority": 1, "weight": 1, "enabled": true},
	})
	key1 := env.createClientKey(t, "tenant-a", []string{"cache-model"})
	key2 := env.createClientKey(t, "tenant-b", []string{"cache-model"})

	status, header, body := env.openai(t, http.MethodPost, "/v1/chat/completions",
		cacheTestPayload("hello cache"), key1)
	if status != 200 || header.Get("X-Plugento-Cache") != "MISS" {
		t.Fatalf("first request status=%d cache=%q body=%s", status, header.Get("X-Plugento-Cache"), body)
	}
	status, header, body2 := env.openai(t, http.MethodPost, "/v1/chat/completions",
		cacheTestPayload("hello cache"), key1)
	if status != 200 || header.Get("X-Plugento-Cache") != "HIT" {
		t.Fatalf("second request status=%d cache=%q body=%s", status, header.Get("X-Plugento-Cache"), body2)
	}
	if string(body) != string(body2) {
		t.Fatalf("cached body mismatch: %s vs %s", body, body2)
	}
	if upstreamCalls.Load() != 1 {
		t.Fatalf("second request should be served from cache, upstream calls=%d", upstreamCalls.Load())
	}

	// 另一个租户的相同请求不得共享缓存
	status, header, _ = env.openai(t, http.MethodPost, "/v1/chat/completions",
		cacheTestPayload("hello cache"), key2)
	if status != 200 || header.Get("X-Plugento-Cache") != "MISS" {
		t.Fatalf("tenant-b request should miss, status=%d cache=%q", status, header.Get("X-Plugento-Cache"))
	}
	if upstreamCalls.Load() != 2 {
		t.Fatalf("tenant-b should call upstream, calls=%d", upstreamCalls.Load())
	}

	// 非零温度不缓存
	tempPayload := cacheTestPayload("hello cache")
	tempPayload["temperature"] = 0.7
	status, header, _ = env.openai(t, http.MethodPost, "/v1/chat/completions", tempPayload, key1)
	if status != 200 || header.Get("X-Plugento-Cache") != "" {
		t.Fatalf("temperature>0 should bypass cache, status=%d cache=%q", status, header.Get("X-Plugento-Cache"))
	}
	if upstreamCalls.Load() != 3 {
		t.Fatalf("temperature>0 should call upstream, calls=%d", upstreamCalls.Load())
	}

	// 管理概览暴露缓存统计
	status, raw := env.admin(t, http.MethodGet, "/admin/api/overview", nil)
	if status != 200 || !strings.Contains(string(raw), `"responseCache"`) ||
		!strings.Contains(string(raw), `"hits":1`) {
		t.Fatalf("overview missing cache stats: %d %s", status, raw)
	}
}

func TestGatewayResponseCacheSemanticMode(t *testing.T) {
	env := newCacheTestEnv(t, 60, 16, true)
	var upstreamCalls atomic.Int32
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		upstreamCalls.Add(1)
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"id":"chatcmpl-2","choices":[{"message":{"role":"assistant","content":"ok"}}],"usage":{"prompt_tokens":10,"completion_tokens":5}}`))
	}))
	defer upstream.Close()
	pid := env.addProvider(t, "semantic-upstream", upstream.URL, "upstream-key")
	env.addModel(t, "cache-model", []map[string]any{
		{"providerId": pid, "upstreamModel": "up-model", "priority": 1, "weight": 1, "enabled": true},
	})
	key := env.createClientKey(t, "semantic-tenant", []string{"cache-model"})

	status, header, _ := env.openai(t, http.MethodPost, "/v1/chat/completions",
		cacheTestPayload("hello   semantic\nworld"), key)
	if status != 200 || header.Get("X-Plugento-Cache") != "MISS" {
		t.Fatalf("first semantic request status=%d cache=%q", status, header.Get("X-Plugento-Cache"))
	}
	status, header, _ = env.openai(t, http.MethodPost, "/v1/chat/completions",
		cacheTestPayload(" hello semantic world "), key)
	if status != 200 || header.Get("X-Plugento-Cache") != "HIT" {
		t.Fatalf("whitespace-only variant should hit semantic cache, status=%d cache=%q", status, header.Get("X-Plugento-Cache"))
	}
	if upstreamCalls.Load() != 1 {
		t.Fatalf("semantic cache should reuse upstream response, calls=%d", upstreamCalls.Load())
	}
}

func TestResponseCacheDisabledByDefaultEnv(t *testing.T) {
	t.Setenv("PLUGENTO_GATEWAY_RESPONSE_CACHE_TTL_SECONDS", "0")
	cfg := config.Load()
	if cfg.ResponseCacheTTLSeconds != 0 {
		t.Fatalf("TTL=0 should disable cache, got %d", cfg.ResponseCacheTTLSeconds)
	}
	env := newCacheTestEnv(t, 0, 0, false)
	if env.gw.cache != nil {
		t.Fatal("gateway cache should be nil when TTL<=0")
	}
	if env.gw.cacheStats()["enabled"].(bool) {
		t.Fatal("disabled cache stats should report enabled=false")
	}
}
