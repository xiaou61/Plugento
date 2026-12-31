package gateway

import (
	"container/list"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"time"
)

// responseCacheEntry 是缓存的非流式上游响应（ADR-0097）。
type responseCacheEntry struct {
	Body          []byte
	ContentType   string
	ProviderID    int64
	ProviderName  string
	KeyID         int64
	KeyName       string
	UpstreamModel string
	ExpiresAt     time.Time
}

type responseCacheItem struct {
	key   string
	entry responseCacheEntry
}

// responseCache 是带 TTL 与 LRU 上限的进程内响应缓存；键含租户（API Key ID），跨租户完全隔离。
type responseCache struct {
	mu        sync.Mutex
	max       int
	ttl       time.Duration
	ll        *list.List
	items     map[string]*list.Element
	hits      uint64
	misses    uint64
	stores    uint64
	evictions uint64
	expired   uint64
}

func newResponseCache(max int, ttl time.Duration) *responseCache {
	if max <= 0 {
		max = 512
	}
	return &responseCache{
		max:   max,
		ttl:   ttl,
		ll:    list.New(),
		items: make(map[string]*list.Element),
	}
}

func (c *responseCache) Get(key string) (responseCacheEntry, bool) {
	if c == nil || key == "" {
		return responseCacheEntry{}, false
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	el, ok := c.items[key]
	if !ok {
		c.misses++
		return responseCacheEntry{}, false
	}
	item := el.Value.(*responseCacheItem)
	if !time.Now().Before(item.entry.ExpiresAt) {
		c.ll.Remove(el)
		delete(c.items, key)
		c.expired++
		c.misses++
		return responseCacheEntry{}, false
	}
	c.ll.MoveToFront(el)
	c.hits++
	return item.entry, true
}

func (c *responseCache) Put(key string, entry responseCacheEntry) {
	if c == nil || key == "" || c.max <= 0 || c.ttl <= 0 {
		return
	}
	entry.ExpiresAt = time.Now().Add(c.ttl)
	c.mu.Lock()
	defer c.mu.Unlock()
	if el, ok := c.items[key]; ok {
		el.Value.(*responseCacheItem).entry = entry
		c.ll.MoveToFront(el)
		c.stores++
		return
	}
	el := c.ll.PushFront(&responseCacheItem{key: key, entry: entry})
	c.items[key] = el
	c.stores++
	for c.ll.Len() > c.max {
		back := c.ll.Back()
		if back == nil {
			break
		}
		item := back.Value.(*responseCacheItem)
		c.ll.Remove(back)
		delete(c.items, item.key)
		c.evictions++
	}
}

func (c *responseCache) Clear() {
	if c == nil {
		return
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	c.ll.Init()
	c.items = make(map[string]*list.Element)
}

func (c *responseCache) Stats() map[string]any {
	if c == nil {
		return map[string]any{"enabled": false}
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	return map[string]any{
		"enabled":    true,
		"entries":    len(c.items),
		"maxEntries": c.max,
		"ttlSeconds": int(c.ttl.Seconds()),
		"hits":       c.hits,
		"misses":     c.misses,
		"stores":     c.stores,
		"evictions":  c.evictions,
		"expired":    c.expired,
	}
}

// responseCacheKey 生成租户隔离的响应缓存键（ADR-0097）。
// 仅缓存确定性的非流式纯文本补全：stream=true、携带 tools/functions、n>1、
// temperature!=0 或 top_p!=1 的请求一律不缓存；未携带客户端 API Key（无租户）也不缓存。
// semantic=true 时对消息文本做空白归一化（规范化缓存键），可复用仅空白不同的等价请求。
func responseCacheKey(tenant, path string, payload map[string]any, semantic bool) (string, bool) {
	if strings.TrimSpace(tenant) == "" || payload == nil {
		return "", false
	}
	if boolValue(payload["stream"]) {
		return "", false
	}
	for _, blocked := range []string{"tools", "functions", "tool_choice", "tool_config", "web_search_options"} {
		if v, ok := payload[blocked]; ok && v != nil {
			return "", false
		}
	}
	if n, ok := payload["n"]; ok && n != nil {
		if f, ok := anyToFloat(n); ok && f > 1 {
			return "", false
		}
	}
	if t, ok := payload["temperature"]; ok && t != nil {
		if f, ok := anyToFloat(t); ok && f != 0 {
			return "", false
		}
	}
	if p, ok := payload["top_p"]; ok && p != nil {
		if f, ok := anyToFloat(p); ok && f != 1 {
			return "", false
		}
	}
	canonical := payload
	if semantic {
		canonical = semanticPayload(payload)
	}
	raw, err := json.Marshal(canonical)
	if err != nil {
		return "", false
	}
	h := sha256.New()
	h.Write([]byte(tenant))
	h.Write([]byte{0})
	h.Write([]byte(path))
	h.Write([]byte{0})
	h.Write(raw)
	return hex.EncodeToString(h.Sum(nil)), true
}

func semanticPayload(payload map[string]any) map[string]any {
	out := make(map[string]any, len(payload))
	for k, v := range payload {
		switch k {
		case "user", "metadata", "stream_options", "stream":
			continue
		}
		out[k] = v
	}
	if msgs, ok := out["messages"].([]any); ok {
		normalized := make([]any, 0, len(msgs))
		for _, raw := range msgs {
			msg, ok := raw.(map[string]any)
			if !ok {
				normalized = append(normalized, raw)
				continue
			}
			copied := make(map[string]any, len(msg))
			for k, v := range msg {
				copied[k] = v
			}
			switch content := copied["content"].(type) {
			case string:
				copied["content"] = normalizeSemanticText(content)
			case []any:
				parts := make([]any, 0, len(content))
				for _, rawPart := range content {
					part, ok := rawPart.(map[string]any)
					if !ok {
						parts = append(parts, rawPart)
						continue
					}
					partCopy := make(map[string]any, len(part))
					for k, v := range part {
						partCopy[k] = v
					}
					if text, ok := partCopy["text"].(string); ok {
						partCopy["text"] = normalizeSemanticText(text)
					}
					parts = append(parts, partCopy)
				}
				copied["content"] = parts
			}
			normalized = append(normalized, copied)
		}
		out["messages"] = normalized
	}
	if input, ok := out["input"].(string); ok {
		out["input"] = normalizeSemanticText(input)
	}
	if prompt, ok := out["prompt"].(string); ok {
		out["prompt"] = normalizeSemanticText(prompt)
	}
	return out
}

func normalizeSemanticText(text string) string {
	return strings.Join(strings.Fields(text), " ")
}

func anyToFloat(v any) (float64, bool) {
	switch value := v.(type) {
	case json.Number:
		f, err := value.Float64()
		return f, err == nil
	case float64:
		return value, true
	case float32:
		return float64(value), true
	case int:
		return float64(value), true
	case int64:
		return float64(value), true
	case string:
		f, err := strconv.ParseFloat(strings.TrimSpace(value), 64)
		return f, err == nil
	}
	return 0, false
}

func (g *Gateway) writeCachedResponse(w http.ResponseWriter, reqID string, entry responseCacheEntry) {
	contentType := entry.ContentType
	if contentType == "" {
		contentType = "application/json"
	}
	w.Header().Set("Content-Type", contentType)
	w.Header().Set("X-Plugento-Request-Id", reqID)
	if entry.ProviderName != "" {
		w.Header().Set("X-Plugento-Provider", entry.ProviderName)
	}
	w.Header().Set("X-Plugento-Cache", "HIT")
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write(entry.Body)
}

func (g *Gateway) cacheStats() map[string]any {
	if g == nil || g.cache == nil {
		return map[string]any{"enabled": false}
	}
	return g.cache.Stats()
}
