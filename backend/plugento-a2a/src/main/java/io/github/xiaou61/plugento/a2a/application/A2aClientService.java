package io.github.xiaou61.plugento.a2a.application;

import io.github.xiaou61.plugento.a2a.persistence.A2aRemoteAgentRow;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.a2a.A2aApi;
import io.github.xiaou61.plugento.kernel.api.a2a.A2aClientApi;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * 远程 A2A Agent 客户端（入站，ADR-0099）：HTTP+JSON 1.0 绑定调用
 * SendMessage（returnImmediately=true）/ GetTask / CancelTask；供工作流 A2A Agent 步骤轮询使用。
 */
@Service
public class A2aClientService implements A2aClientApi {

    private static final Set<String> TERMINAL = Set.of("COMPLETED", "FAILED", "CANCELED", "REJECTED");
    private static final int MAX_TEXT_CHARS = 32000;

    private final A2aRemoteAgentService remoteAgentService;
    private final A2aHttpClient httpClient;

    public A2aClientService(A2aRemoteAgentService remoteAgentService, A2aHttpClient httpClient) {
        this.remoteAgentService = remoteAgentService;
        this.httpClient = httpClient;
    }

    @Override
    public void requireEnabledRemoteAgent(long workspaceId, long remoteAgentId, String prefix) {
        remoteAgentService.requireEnabled(workspaceId, remoteAgentId, prefix);
    }

    @Override
    public RemoteTaskHandle startTask(long workspaceId, long userId, long remoteAgentId, String text) {
        A2aRemoteAgentRow row = remoteAgentService.requireEnabled(workspaceId, remoteAgentId, "");
        String content = text == null ? "" : text.trim();
        if (content.isEmpty()) {
            throw new IllegalArgumentException("发送给远程 A2A Agent 的消息不能为空");
        }
        if (content.length() > MAX_TEXT_CHARS) {
            throw new IllegalArgumentException("发送给远程 A2A Agent 的消息过长（最多 " + MAX_TEXT_CHARS + " 字符）");
        }
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("messageId", UUID.randomUUID().toString());
        message.put("role", "ROLE_USER");
        message.put("parts", List.of(Map.of("text", content)));
        Map<String, Object> configuration = new LinkedHashMap<>();
        configuration.put("acceptedOutputModes", List.of("text/plain"));
        configuration.put("returnImmediately", true);
        Map<String, Object> request = new LinkedHashMap<>();
        if (row.tenant != null && !row.tenant.isBlank()) {
            request.put("tenant", row.tenant);
        }
        request.put("message", message);
        request.put("configuration", configuration);
        String url = A2aHttpClient.resolve(row.endpointUrl, "/message:send");
        A2aHttpClient.HttpResult response;
        try {
            response = httpClient.post(url, "远程 A2A SendMessage", Utils.stringify(request),
                    protocolHeaders(row));
        } catch (RuntimeException e) {
            remoteAgentService.recordLastError(workspaceId, remoteAgentId, Utils.errorMessage(e, 500));
            throw new IllegalArgumentException("调用远程 A2A Agent 失败：" + Utils.errorMessage(e, 300));
        }
        if (response.status() < 200 || response.status() >= 300) {
            String detail = "HTTP " + response.status() + "：" + extractError(response.body());
            remoteAgentService.recordLastError(workspaceId, remoteAgentId, detail);
            throw new IllegalArgumentException("远程 A2A Agent 返回错误：" + Utils.truncate(detail, 400));
        }
        Map<String, Object> body = parseObject(response.body(), "远程 A2A SendMessage 响应不是合法 JSON");
        Map<String, Object> task = A2aJson.map(body.get("task"));
        if (task == null && body.containsKey("status")) {
            task = body;
        }
        if (task != null) {
            String taskId = A2aJson.text(task, "id");
            String state = stateOf(A2aJson.map(task.get("status")));
            return new RemoteTaskHandle(taskId, state, extractTaskOutput(task),
                    stateMessage(A2aJson.map(task.get("status")), state));
        }
        Map<String, Object> directMessage = A2aJson.map(body.get("message"));
        if (directMessage != null) {
            return new RemoteTaskHandle(null, "COMPLETED", extractPartsText(directMessage.get("parts")), null);
        }
        throw new IllegalArgumentException("远程 A2A SendMessage 响应缺少 task 或 message");
    }

    @Override
    public RemoteTaskState getTask(long workspaceId, long userId, long remoteAgentId, String taskId) {
        A2aRemoteAgentRow row = remoteAgentService.requireEnabled(workspaceId, remoteAgentId, "");
        if (taskId == null || taskId.isBlank()) {
            throw new IllegalArgumentException("远程 A2A 任务 ID 不能为空");
        }
        String url = A2aHttpClient.resolve(row.endpointUrl, "/tasks/" + encodePath(taskId))
                + (row.tenant != null && !row.tenant.isBlank() ? "?tenant=" + encodeQuery(row.tenant) : "");
        A2aHttpClient.HttpResult response;
        try {
            response = httpClient.get(url, "远程 A2A GetTask", protocolHeaders(row));
        } catch (RuntimeException e) {
            remoteAgentService.recordLastError(workspaceId, remoteAgentId, Utils.errorMessage(e, 500));
            throw new IllegalArgumentException("查询远程 A2A 任务失败：" + Utils.errorMessage(e, 300));
        }
        if (response.status() < 200 || response.status() >= 300) {
            String detail = "HTTP " + response.status() + "：" + extractError(response.body());
            remoteAgentService.recordLastError(workspaceId, remoteAgentId, detail);
            throw new IllegalArgumentException("查询远程 A2A 任务失败：" + Utils.truncate(detail, 400));
        }
        Map<String, Object> body = parseObject(response.body(), "远程 A2A GetTask 响应不是合法 JSON");
        Map<String, Object> task = A2aJson.map(body.get("task"));
        if (task == null) {
            task = body;
        }
        Map<String, Object> status = A2aJson.map(task.get("status"));
        String state = stateOf(status);
        return new RemoteTaskState(state, extractTaskOutput(task), stateMessage(status, state),
                TERMINAL.contains(state));
    }

    @Override
    public void cancelTask(long workspaceId, long userId, long remoteAgentId, String taskId) {
        if (taskId == null || taskId.isBlank()) {
            return;
        }
        try {
            A2aRemoteAgentRow row = remoteAgentService.requireEnabled(workspaceId, remoteAgentId, "");
            Map<String, Object> body = new LinkedHashMap<>();
            if (row.tenant != null && !row.tenant.isBlank()) {
                body.put("tenant", row.tenant);
            }
            body.put("id", taskId);
            String url = A2aHttpClient.resolve(row.endpointUrl, "/tasks/" + encodePath(taskId) + ":cancel");
            httpClient.post(url, "远程 A2A CancelTask", Utils.stringify(body), protocolHeaders(row));
        } catch (RuntimeException ignored) {
            // 尽力而为：取消失败不阻塞本地步骤收尾
        }
    }

    private Map<String, String> protocolHeaders(A2aRemoteAgentRow row) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/a2a+json");
        headers.put("A2A-Version", A2aApi.PROTOCOL_VERSION);
        headers.putAll(remoteAgentService.authHeaders(row));
        return headers;
    }

    private static Map<String, Object> parseObject(String body, String errorMessage) {
        try {
            Map<String, Object> parsed = A2aJson.map(Utils.jsonMapper().readValue(
                    body == null ? "" : body, Object.class));
            if (parsed == null) {
                throw new IllegalArgumentException(errorMessage);
            }
            return parsed;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(errorMessage);
        }
    }

    private static String stateOf(Map<String, Object> status) {
        if (status == null) {
            return "WORKING";
        }
        String raw = A2aJson.textOrEmpty(status, "state").trim().toUpperCase(Locale.ROOT);
        if (raw.startsWith("TASK_STATE_")) {
            raw = raw.substring("TASK_STATE_".length());
        }
        return switch (raw) {
            case "SUBMITTED", "WORKING", "COMPLETED", "FAILED", "CANCELED", "REJECTED",
                    "INPUT_REQUIRED", "AUTH_REQUIRED" -> raw;
            case "CANCELLED" -> "CANCELED";
            default -> "WORKING";
        };
    }

    private static String stateMessage(Map<String, Object> status, String state) {
        if (status == null) {
            return null;
        }
        if (!TERMINAL.contains(state) && !"INPUT_REQUIRED".equals(state) && !"AUTH_REQUIRED".equals(state)) {
            return null;
        }
        Map<String, Object> message = A2aJson.map(status.get("message"));
        if (message == null) {
            return null;
        }
        String text = extractPartsText(message.get("parts"));
        return text == null || text.isBlank() ? null : Utils.truncate(text, 1000);
    }

    private static String extractTaskOutput(Map<String, Object> task) {
        if (task == null) {
            return null;
        }
        List<Object> artifacts = A2aJson.list(task.get("artifacts"));
        if (artifacts != null) {
            List<String> chunks = new ArrayList<>();
            for (Object item : artifacts) {
                Map<String, Object> artifact = A2aJson.map(item);
                if (artifact == null) {
                    continue;
                }
                String text = extractPartsText(artifact.get("parts"));
                if (text != null && !text.isBlank()) {
                    chunks.add(text);
                }
            }
            if (!chunks.isEmpty()) {
                return String.join("\n\n", chunks);
            }
        }
        Map<String, Object> status = A2aJson.map(task.get("status"));
        if (status != null) {
            Map<String, Object> statusMessage = A2aJson.map(status.get("message"));
            if (statusMessage != null) {
                String text = extractPartsText(statusMessage.get("parts"));
                if (text != null && !text.isBlank()) {
                    return text;
                }
            }
        }
        List<Object> history = A2aJson.list(task.get("history"));
        if (history != null) {
            List<Object> reversed = new ArrayList<>(history);
            java.util.Collections.reverse(reversed);
            for (Object item : reversed) {
                Map<String, Object> message = A2aJson.map(item);
                if (message == null) {
                    continue;
                }
                if ("ROLE_AGENT".equals(A2aJson.textOrEmpty(message, "role"))
                        || "ROLE_UNSPECIFIED".equals(A2aJson.textOrEmpty(message, "role"))
                        || A2aJson.textOrEmpty(message, "role").isEmpty()) {
                    String text = extractPartsText(message.get("parts"));
                    if (text != null && !text.isBlank()) {
                        return text;
                    }
                }
            }
        }
        return null;
    }

    private static String extractPartsText(Object partsValue) {
        List<Object> parts = A2aJson.list(partsValue);
        if (parts == null) {
            return null;
        }
        List<String> chunks = new ArrayList<>();
        for (Object item : parts) {
            Map<String, Object> part = A2aJson.map(item);
            if (part == null) {
                continue;
            }
            if (part.get("text") instanceof String s && !s.isEmpty()) {
                chunks.add(s);
            } else if (part.containsKey("data")) {
                chunks.add(Utils.stringify(part.get("data")));
            }
        }
        return chunks.isEmpty() ? null : String.join("\n", chunks);
    }

    private static String extractError(String body) {
        if (body == null || body.isBlank()) {
            return "空响应";
        }
        try {
            Map<String, Object> parsed = A2aJson.map(Utils.jsonMapper().readValue(body, Object.class));
            if (parsed != null) {
                Map<String, Object> error = A2aJson.map(parsed.get("error"));
                if (error != null) {
                    String message = A2aJson.textOrEmpty(error, "message");
                    String reason = A2aJson.textOrEmpty(error, "reason");
                    if (!message.isBlank()) {
                        return reason.isBlank() ? message : reason + "：" + message;
                    }
                }
                if (parsed.get("error") instanceof String s && !s.isBlank()) {
                    return s;
                }
            }
        } catch (RuntimeException ignored) {
            // 非 JSON 错误体按文本截断返回
        }
        return Utils.truncate(body.trim(), 200);
    }

    private static String encodePath(String value) {
        return URLEncoder.encode(value.trim(), StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String encodeQuery(String value) {
        return URLEncoder.encode(value.trim(), StandardCharsets.UTF_8);
    }
}
