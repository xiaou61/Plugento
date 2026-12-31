package io.github.xiaou61.plugento.a2a.application;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.a2a.A2aApi;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 远程 Agent Card 解析（A2A v1.0）：校验必填字段并选择 HTTP+JSON 1.0 接口（读取 endpointUrl 与可选 tenant），
 * 提取名称/描述/能力/技能供管理端展示与远程调用；仅支持 HTTP+JSON 绑定（gRPC / JSON-RPC 后置）。
 */
public final class A2aCardParser {

    public record ParsedCard(String name, String description, String endpointUrl, String protocolBinding,
            String protocolVersion, String tenant, String version, List<A2aApi.SkillView> skills,
            Boolean streaming, String rawCardJson) {}

    private static final int MAX_SKILLS = 50;

    private A2aCardParser() {}

    public static ParsedCard parse(Map<String, Object> card, String rawCardJson) {
        if (card == null) {
            throw new IllegalArgumentException("远程 Agent Card 不是 JSON 对象");
        }
        String name = A2aJson.textOrEmpty(card, "name").trim();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("远程 Agent Card 缺少 name");
        }
        String description = Utils.truncate(A2aJson.textOrEmpty(card, "description").trim(), 1000);
        List<Object> interfaces = A2aJson.list(card.get("supportedInterfaces"));
        if (interfaces == null || interfaces.isEmpty()) {
            throw new IllegalArgumentException("远程 Agent Card 缺少 supportedInterfaces");
        }
        Map<String, Object> selected = null;
        String seenHttpJsonVersion = null;
        for (Object item : interfaces) {
            Map<String, Object> iface = A2aJson.map(item);
            if (iface == null) {
                continue;
            }
            String binding = A2aJson.textOrEmpty(iface, "protocolBinding").trim();
            if (!A2aApi.BINDING_HTTP_JSON.equalsIgnoreCase(binding)) {
                continue;
            }
            String version = A2aJson.textOrEmpty(iface, "protocolVersion").trim();
            if (seenHttpJsonVersion == null) {
                seenHttpJsonVersion = version;
            }
            if (A2aApi.PROTOCOL_VERSION.equals(version)) {
                selected = iface;
                break;
            }
        }
        if (selected == null) {
            if (seenHttpJsonVersion != null) {
                throw new IllegalArgumentException("远程 Agent Card 的 HTTP+JSON 接口仅支持 A2A 协议版本 1.0（远程声明："
                        + seenHttpJsonVersion + "）");
            }
            throw new IllegalArgumentException("远程 Agent Card 未声明 HTTP+JSON 接口（当前仅支持 HTTP+JSON 绑定）");
        }
        String endpointUrl = A2aJson.textOrEmpty(selected, "url").trim();
        if (endpointUrl.isEmpty()) {
            throw new IllegalArgumentException("远程 Agent Card 的 HTTP+JSON 接口缺少 url");
        }
        String tenant = A2aJson.text(selected, "tenant");
        if (tenant != null && tenant.isBlank()) {
            tenant = null;
        }
        List<A2aApi.SkillView> skills = new ArrayList<>();
        List<Object> rawSkills = A2aJson.list(card.get("skills"));
        if (rawSkills != null) {
            for (Object item : rawSkills) {
                if (skills.size() >= MAX_SKILLS) {
                    break;
                }
                Map<String, Object> skill = A2aJson.map(item);
                if (skill == null) {
                    continue;
                }
                String id = Utils.truncate(A2aJson.textOrEmpty(skill, "id").trim(), 100);
                String skillName = Utils.truncate(A2aJson.textOrEmpty(skill, "name").trim(), 200);
                String skillDesc = Utils.truncate(A2aJson.textOrEmpty(skill, "description").trim(), 1000);
                skills.add(new A2aApi.SkillView(id.isEmpty() ? "skill-" + (skills.size() + 1) : id,
                        skillName.isEmpty() ? id : skillName, skillDesc,
                        stringList(skill.get("tags")), stringList(skill.get("examples"))));
            }
        }
        Boolean streaming = null;
        Map<String, Object> capabilities = A2aJson.map(card.get("capabilities"));
        if (capabilities != null) {
            streaming = A2aJson.bool(capabilities, "streaming");
        }
        String version = Utils.truncate(A2aJson.textOrEmpty(card, "version").trim(), 64);
        return new ParsedCard(Utils.truncate(name, 200), description, endpointUrl, A2aApi.BINDING_HTTP_JSON,
                A2aApi.PROTOCOL_VERSION, tenant == null ? null : Utils.truncate(tenant, 200),
                version.isEmpty() ? "0" : version, List.copyOf(skills), streaming, rawCardJson);
    }

    private static List<String> stringList(Object value) {
        List<String> out = new ArrayList<>();
        List<Object> raw = A2aJson.list(value);
        if (raw != null) {
            for (Object item : raw) {
                if (item instanceof String s && !s.isBlank() && out.size() < 20) {
                    out.add(Utils.truncate(s.trim(), 100));
                }
            }
        }
        return out;
    }
}
