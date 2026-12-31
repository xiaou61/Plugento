package io.github.xiaou61.plugento.eval.application;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.tool.ToolMockApi;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 评测模拟环境配置解析（ADR-0106）：把用例 mockResponses（Map/JSON）解析为 ToolMockApi.MockConfig。
 *
 * <p>支持两种写法：
 * <pre>
 * {"tools": {"query_order": "订单已发货", "pay": [{"output":"支付成功"}, {"output":"余额不足","error":true}],
 *            "refund": {"description":"退款","inputSchema":{"type":"object"},"responses":["退款成功"]}},
 *  "http": [{"match":"/orders/","status":200,"body":"{\"status\":\"已发货\"}"}]}
 * </pre>
 * tools 也可以写成数组：[{"name":"query_order","inputSchema":{...},"responses":["..."]}]。
 * http 非空时自动暴露模拟工具 http_request（入参 url/method/body），按 match 子串顺序匹配返回。
 */
public final class EvalMocks {

    private static final int MAX_TOOLS = 20;
    private static final int MAX_HTTP = 20;
    private static final int MAX_RESPONSES = 20;
    private static final int MAX_OUTPUT_CHARS = 20000;
    private static final String DEFAULT_SCHEMA = "{\"type\":\"object\"}";

    private EvalMocks() {}

    public static ToolMockApi.MockConfig parse(Object raw) {
        if (raw == null) {
            return new ToolMockApi.MockConfig(List.of(), List.of());
        }
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("mockResponses 必须是 JSON 对象");
        }
        List<ToolMockApi.MockTool> tools = parseTools(map.get("tools"));
        List<ToolMockApi.MockHttpResponse> http = parseHttp(map.get("http"));
        return new ToolMockApi.MockConfig(tools, http);
    }

    public static boolean isEmpty(ToolMockApi.MockConfig config) {
        return config == null || config.isEmpty();
    }

    private static List<ToolMockApi.MockTool> parseTools(Object raw) {
        if (raw == null) {
            return List.of();
        }
        List<ToolMockApi.MockTool> out = new ArrayList<>();
        if (raw instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String name = entry.getKey() == null ? "" : String.valueOf(entry.getKey()).trim();
                out.add(parseTool(name, entry.getValue()));
            }
        } else if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> spec)) {
                    throw new IllegalArgumentException("mockResponses.tools 数组元素必须是对象");
                }
                String name = spec.get("name") == null ? "" : String.valueOf(spec.get("name")).trim();
                out.add(parseTool(name, spec));
            }
        } else {
            throw new IllegalArgumentException("mockResponses.tools 必须是对象或数组");
        }
        if (out.size() > MAX_TOOLS) {
            throw new IllegalArgumentException("mockResponses.tools 最多 " + MAX_TOOLS + " 个");
        }
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (ToolMockApi.MockTool tool : out) {
            if (!seen.add(tool.name())) {
                throw new IllegalArgumentException("mockResponses.tools 工具名重复：" + tool.name());
            }
        }
        return List.copyOf(out);
    }

    private static ToolMockApi.MockTool parseTool(String rawName, Object spec) {
        String name = rawName;
        String description = "模拟工具（评测 mock 环境）";
        String schemaJson = DEFAULT_SCHEMA;
        boolean readOnly = true;
        Object responsesRaw = spec;
        if (spec instanceof Map<?, ?> map) {
            if (name.isEmpty() && map.get("name") != null) {
                name = String.valueOf(map.get("name")).trim();
            }
            if (map.get("description") != null) {
                String text = String.valueOf(map.get("description")).trim();
                if (!text.isEmpty()) {
                    description = Utils.truncate(text, 200);
                }
            }
            Object schema = map.get("inputSchema");
            if (schema != null) {
                schemaJson = schema instanceof String text ? text
                        : Utils.stringifyOrFallback(schema, DEFAULT_SCHEMA);
                validateJsonObject(schemaJson, "mockResponses.tools." + rawName + ".inputSchema");
            }
            if (map.get("readOnly") instanceof Boolean flag) {
                readOnly = flag;
            }
            responsesRaw = map.containsKey("responses") ? map.get("responses") : map.get("output");
        }
        validateToolName(name);
        List<ToolMockApi.MockResponse> responses = parseResponses(responsesRaw);
        return new ToolMockApi.MockTool(name, description, schemaJson, readOnly, responses);
    }

    private static List<ToolMockApi.MockResponse> parseResponses(Object raw) {
        List<ToolMockApi.MockResponse> out = new ArrayList<>();
        if (raw == null) {
            out.add(new ToolMockApi.MockResponse("", false));
        } else if (raw instanceof List<?> list) {
            for (Object item : list) {
                out.add(parseResponse(item));
            }
        } else {
            out.add(parseResponse(raw));
        }
        if (out.isEmpty()) {
            out.add(new ToolMockApi.MockResponse("", false));
        }
        if (out.size() > MAX_RESPONSES) {
            throw new IllegalArgumentException("mockResponses 单工具响应最多 " + MAX_RESPONSES + " 条");
        }
        return List.copyOf(out);
    }

    private static ToolMockApi.MockResponse parseResponse(Object item) {
        if (item instanceof Map<?, ?> map) {
            Object output = map.get("output");
            String text = output == null ? "" : String.valueOf(output);
            if (text.length() > MAX_OUTPUT_CHARS) {
                throw new IllegalArgumentException("mockResponses 响应内容不能超过 " + MAX_OUTPUT_CHARS + " 字符");
            }
            boolean error = map.get("error") instanceof Boolean flag && flag;
            return new ToolMockApi.MockResponse(text, error);
        }
        String text = item == null ? "" : String.valueOf(item);
        if (text.length() > MAX_OUTPUT_CHARS) {
            throw new IllegalArgumentException("mockResponses 响应内容不能超过 " + MAX_OUTPUT_CHARS + " 字符");
        }
        return new ToolMockApi.MockResponse(text, false);
    }

    private static List<ToolMockApi.MockHttpResponse> parseHttp(Object raw) {
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException("mockResponses.http 必须是数组");
        }
        if (list.size() > MAX_HTTP) {
            throw new IllegalArgumentException("mockResponses.http 最多 " + MAX_HTTP + " 条");
        }
        List<ToolMockApi.MockHttpResponse> out = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException("mockResponses.http 数组元素必须是对象");
            }
            String match = map.get("match") == null ? "" : String.valueOf(map.get("match")).trim();
            int status = intValue(map.get("status"), 200);
            if (status < 100 || status > 599) {
                throw new IllegalArgumentException("mockResponses.http.status 需在 100~599 之间");
            }
            Object bodyRaw = map.get("body");
            String body;
            if (bodyRaw == null) {
                body = "";
            } else if (bodyRaw instanceof String text) {
                body = text;
            } else {
                body = Utils.stringifyOrFallback(bodyRaw, "");
            }
            if (body.length() > MAX_OUTPUT_CHARS) {
                throw new IllegalArgumentException("mockResponses.http.body 不能超过 " + MAX_OUTPUT_CHARS + " 字符");
            }
            out.add(new ToolMockApi.MockHttpResponse(match, status, body));
        }
        return List.copyOf(out);
    }

    private static void validateToolName(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("mockResponses.tools 工具名不能为空");
        }
        if (name.length() > 100) {
            throw new IllegalArgumentException("mockResponses.tools 工具名不能超过 100 字符");
        }
    }

    private static void validateJsonObject(String json, String field) {
        try {
            var node = Utils.jsonMapper().readTree(json);
            if (node == null || !node.isObject()) {
                throw new IllegalArgumentException(field + " 必须是 JSON 对象");
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException(field + " 不是合法 JSON：" + e.getMessage());
        }
    }

    private static int intValue(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException e) {
                return fallback;
            }
        }
        return fallback;
    }

    /** 供 UI/文档展示的规范化 JSON。 */
    public static String normalize(Map<String, Object> raw) {
        ToolMockApi.MockConfig config = parse(raw);
        if (config.isEmpty()) {
            return null;
        }
        Map<String, Object> canonical = new LinkedHashMap<>();
        if (!config.tools().isEmpty()) {
            List<Map<String, Object>> tools = new ArrayList<>();
            for (ToolMockApi.MockTool tool : config.tools()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("name", tool.name());
                item.put("description", tool.description());
                item.put("inputSchema", tool.inputSchemaJson());
                item.put("readOnly", tool.readOnly());
                List<Map<String, Object>> responses = new ArrayList<>();
                for (ToolMockApi.MockResponse response : tool.responses()) {
                    Map<String, Object> r = new LinkedHashMap<>();
                    r.put("output", response.output());
                    r.put("error", response.error());
                    responses.add(r);
                }
                item.put("responses", responses);
                tools.add(item);
            }
            canonical.put("tools", tools);
        }
        if (!config.http().isEmpty()) {
            List<Map<String, Object>> http = new ArrayList<>();
            for (ToolMockApi.MockHttpResponse response : config.http()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("match", response.match());
                item.put("status", response.status());
                item.put("body", response.body());
                http.add(item);
            }
            canonical.put("http", http);
        }
        return Utils.stringifyOrFallback(canonical, null);
    }

    /** 把存储的 JSON 还原为前端可用的 Map（解析失败返回 null）。 */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> toMap(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            Object parsed = Utils.jsonMapper().readValue(json, Map.class);
            return parsed instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
        } catch (Exception e) {
            return null;
        }
    }
}
