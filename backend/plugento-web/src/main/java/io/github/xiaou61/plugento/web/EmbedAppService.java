package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.admin.AgentProfileApi;
import io.github.xiaou61.plugento.kernel.api.chat.ChatApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.web.persistence.EmbedAppMapper;
import io.github.xiaou61.plugento.web.persistence.EmbedAppRow;
import io.github.xiaou61.plugento.web.persistence.EmbedConversationMapper;
import io.github.xiaou61.plugento.web.persistence.EmbedConversationRow;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 网页嵌入应用管理（ADR-0085）：仅 ADMIN 管理，公开端点按 publicKey + 来源白名单访问。 */
@Service
public class EmbedAppService {

    private static final SecureRandom RANDOM = new SecureRandom();

    public record EmbedAppView(long id, String name, String publicKey, long agentProfileId, String title,
            List<String> allowedOrigins, boolean enabled, Instant createdAt, Instant updatedAt) {}

    public record Input(String name, Long agentProfileId, String title, List<String> allowedOrigins,
            Boolean enabled) {}

    /** 公开端点使用的嵌入应用视图（不暴露持久化行类型给控制器）。 */
    public record PublicEmbedApp(long id, long workspaceId, String name, String publicKey, long agentProfileId,
            String title, long createdBy, List<String> allowedOrigins) {}

    private final EmbedAppMapper appMapper;
    private final EmbedConversationMapper conversationMapper;
    private final AgentProfileApi agentProfileApi;
    private final ChatApi chatApi;

    public EmbedAppService(EmbedAppMapper appMapper, EmbedConversationMapper conversationMapper,
            AgentProfileApi agentProfileApi, ChatApi chatApi) {
        this.appMapper = appMapper;
        this.conversationMapper = conversationMapper;
        this.agentProfileApi = agentProfileApi;
        this.chatApi = chatApi;
    }

    public PageResult<EmbedAppView> list(long workspaceId, PageQuery query) {
        List<EmbedAppView> items = appMapper.listByWorkspace(workspaceId).stream().map(this::toView).toList();
        return PageResult.slice(items, query);
    }

    @Transactional
    public EmbedAppView create(long workspaceId, long actorId, Input input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String name = Utils.requireText(input.name(), "名称", 100);
        if (input.agentProfileId() == null) {
            throw new IllegalArgumentException("请选择绑定的 Agent");
        }
        AgentProfileApi.AgentProfileView agent = requireAgent(workspaceId, input.agentProfileId());
        String title = input.title() == null || input.title().isBlank()
                ? Utils.truncate(agent.name(), 120)
                : Utils.requireText(input.title(), "标题", 120);
        List<String> origins = EmbedOriginPolicy.normalizeOrigins(input.allowedOrigins());
        byte[] raw = new byte[12];
        RANDOM.nextBytes(raw);
        Instant now = Instant.now();
        EmbedAppRow row = new EmbedAppRow();
        row.workspaceId = workspaceId;
        row.name = name;
        row.publicKey = "emb_" + HexFormat.of().formatHex(raw);
        row.agentProfileId = agent.id();
        row.title = title;
        row.allowedOriginsJson = Utils.stringify(origins);
        row.enabled = input.enabled() == null || input.enabled();
        row.createdBy = actorId;
        row.createdAt = now;
        row.updatedAt = now;
        appMapper.insert(row);
        AuditChanges.record("embed_app", null, snapshot(row));
        return toView(row);
    }

    @Transactional
    public EmbedAppView update(long workspaceId, long id, Input input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        EmbedAppRow row = appMapper.findById(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("嵌入应用不存在：" + id));
        Map<String, Object> before = snapshot(row);
        if (input.name() != null) {
            row.name = Utils.requireText(input.name(), "名称", 100);
        }
        if (input.agentProfileId() != null) {
            AgentProfileApi.AgentProfileView agent = requireAgent(workspaceId, input.agentProfileId());
            row.agentProfileId = agent.id();
        }
        if (input.title() != null) {
            row.title = Utils.requireText(input.title(), "标题", 120);
        }
        if (input.allowedOrigins() != null) {
            List<String> origins = EmbedOriginPolicy.normalizeOrigins(input.allowedOrigins());
            row.allowedOriginsJson = Utils.stringify(origins);
        }
        if (input.enabled() != null) {
            row.enabled = input.enabled();
        }
        row.updatedAt = Instant.now();
        appMapper.update(row);
        AuditChanges.record("embed_app", before, snapshot(row));
        return toView(row);
    }

    @Transactional
    public void delete(long workspaceId, long id) {
        EmbedAppRow row = appMapper.findById(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("嵌入应用不存在：" + id));
        Map<String, Object> before = snapshot(row);
        for (EmbedConversationRow conversation : conversationMapper.listByEmbedApp(id)) {
            try {
                chatApi.deleteSession(workspaceId, row.createdBy, conversation.sessionId);
            } catch (RuntimeException ignored) {
                // 访客会话可能已被清理，删除失败不影响移除嵌入应用
            }
        }
        conversationMapper.deleteByEmbedApp(id);
        appMapper.deleteById(id, workspaceId);
        AuditChanges.record("embed_app", before, null);
    }

    /** 公开端点查找启用中的嵌入应用；不存在或已停用统一 404。 */
    public PublicEmbedApp requirePublic(String publicKey) {
        if (publicKey == null || publicKey.isBlank()) {
            throw new NotFoundException("嵌入应用不存在或已停用");
        }
        EmbedAppRow row = appMapper.findByPublicKey(publicKey.trim())
                .orElseThrow(() -> new NotFoundException("嵌入应用不存在或已停用"));
        if (row.enabled != null && !row.enabled) {
            throw new NotFoundException("嵌入应用不存在或已停用");
        }
        return new PublicEmbedApp(row.id, row.workspaceId, row.name, row.publicKey, row.agentProfileId,
                row.title, row.createdBy, parseOrigins(row.allowedOriginsJson));
    }

    private AgentProfileApi.AgentProfileView requireAgent(long workspaceId, long agentProfileId) {
        AgentProfileApi.AgentProfileView agent;
        try {
            agent = agentProfileApi.get(workspaceId, agentProfileId);
        } catch (NotFoundException e) {
            throw new IllegalArgumentException("绑定的 Agent 不存在：" + agentProfileId);
        }
        if (!agent.enabled()) {
            throw new IllegalArgumentException("绑定的 Agent 已停用");
        }
        return agent;
    }

    private EmbedAppView toView(EmbedAppRow row) {
        return new EmbedAppView(row.id, row.name, row.publicKey, row.agentProfileId, row.title,
                parseOrigins(row.allowedOriginsJson), row.enabled == null || row.enabled,
                row.createdAt, row.updatedAt);
    }

    static List<String> parseOrigins(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            Object parsed = Utils.jsonMapper().readValue(json, Object.class);
            if (parsed instanceof List<?> list) {
                List<String> out = new ArrayList<>();
                for (Object item : list) {
                    if (item != null) {
                        out.add(String.valueOf(item));
                    }
                }
                return List.copyOf(out);
            }
        } catch (RuntimeException ignored) {
            // 损坏的来源配置按仅同源处理更安全
        }
        return List.of();
    }

    private static Map<String, Object> snapshot(EmbedAppRow row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", row.id);
        out.put("name", row.name);
        out.put("publicKey", row.publicKey);
        out.put("agentProfileId", row.agentProfileId);
        out.put("title", row.title);
        out.put("allowedOrigins", parseOrigins(row.allowedOriginsJson));
        out.put("enabled", row.enabled);
        out.put("createdBy", row.createdBy);
        return out;
    }
}
