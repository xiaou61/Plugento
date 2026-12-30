package io.github.xiaou61.plugento.channel.im;

import io.github.xiaou61.plugento.channel.im.persistence.ImChannelMapper;
import io.github.xiaou61.plugento.channel.im.persistence.ImChannelRow;
import io.github.xiaou61.plugento.channel.im.persistence.ImConfirmationMapper;
import io.github.xiaou61.plugento.channel.im.persistence.ImConfirmationRow;
import io.github.xiaou61.plugento.channel.im.persistence.ImConversationMapper;
import io.github.xiaou61.plugento.channel.im.persistence.ImConversationRow;
import io.github.xiaou61.plugento.channel.im.persistence.ImGroupSessionMapper;
import io.github.xiaou61.plugento.channel.im.persistence.ImGroupSessionRow;
import io.github.xiaou61.plugento.channel.im.persistence.ImInboundMapper;
import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.admin.AuditLogApi;
import io.github.xiaou61.plugento.kernel.api.channel.ChannelCard;
import io.github.xiaou61.plugento.kernel.api.channel.GroupRateLimiter;
import io.github.xiaou61.plugento.kernel.api.channel.ImChannelApi;
import io.github.xiaou61.plugento.kernel.api.chat.AccessDeniedException;
import io.github.xiaou61.plugento.kernel.api.chat.ChatApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.chat.RunStreamEvent;
import io.github.xiaou61.plugento.kernel.api.chat.RunSubscription;
import io.github.xiaou61.plugento.kernel.api.chat.RunView;
import io.github.xiaou61.plugento.kernel.api.identity.ExternalIdentityResolver;
import io.github.xiaou61.plugento.kernel.api.security.SecretCipher;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.api.trigger.TriggerDispatchApi;
import io.github.xiaou61.plugento.kernel.api.workflow.ApprovalCommand;
import io.github.xiaou61.plugento.kernel.api.workflow.WorkflowApi;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** 钉钉 / 飞书机器人双向渠道：回调验签/解密、去重、消息触发 Run、群聊 @ 触发、文本确认、审批指令与澄清编号问答。 */
@Service
public class ImChannelService implements ImChannelApi {

    private static final Logger log = LoggerFactory.getLogger(ImChannelService.class);
    private static final Pattern CHANNEL_KEY = Pattern.compile("^[a-z0-9][a-z0-9-]{1,63}$");
    private static final Pattern SECRET_JSON = Pattern.compile(
            "(?i)(\"(?:apiKey|api_key|token|password|secret|authorization|accessToken)\"\\s*:\\s*\")[^\"]*(\")");
    private static final String TOOL_ASK_USER_QUESTION = "ask_user_question";
    private static final List<String> TYPES = List.of("dingtalk", "feishu");

    private final ImChannelMapper channelMapper;
    private final ImConversationMapper conversationMapper;
    private final ImInboundMapper inboundMapper;
    private final ImConfirmationMapper confirmationMapper;
    private final ImGroupSessionMapper groupSessionMapper;
    private final ExternalIdentityResolver identityResolver;
    private final ChatApi chatApi;
    private final AuditLogApi auditLogApi;
    private final SecretCipher secretCipher;
    private final PlatformSettingsApi settingsApi;
    private final TriggerDispatchApi triggerDispatch;
    private final ObjectProvider<WorkflowApi> workflowApi;
    private final ImReplyClient replyClient = new ImReplyClient();
    private final GroupRateLimiter rateLimiter = new GroupRateLimiter();
    private final Map<String, PendingClarify> pendingClarifyOptions = new ConcurrentHashMap<>();

    public ImChannelService(ImChannelMapper channelMapper, ImConversationMapper conversationMapper,
            ImInboundMapper inboundMapper, ImConfirmationMapper confirmationMapper,
            ImGroupSessionMapper groupSessionMapper, ExternalIdentityResolver identityResolver, ChatApi chatApi,
            AuditLogApi auditLogApi, SecretCipher secretCipher, PlatformSettingsApi settingsApi,
            TriggerDispatchApi triggerDispatch, ObjectProvider<WorkflowApi> workflowApi) {
        this.channelMapper = channelMapper;
        this.conversationMapper = conversationMapper;
        this.inboundMapper = inboundMapper;
        this.confirmationMapper = confirmationMapper;
        this.groupSessionMapper = groupSessionMapper;
        this.identityResolver = identityResolver;
        this.chatApi = chatApi;
        this.auditLogApi = auditLogApi;
        this.secretCipher = secretCipher;
        this.settingsApi = settingsApi;
        this.triggerDispatch = triggerDispatch;
        this.workflowApi = workflowApi;
    }

    // ---------- 管理端配置 ----------

    @Override
    public List<ChannelView> list(long workspaceId) {
        return channelMapper.listByWorkspace(workspaceId).stream().map(this::toView).toList();
    }

    @Override
    @Transactional
    public ChannelView create(long workspaceId, long actorId, ChannelInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String type = normalizeType(input.channelType());
        String channelKey = input.channelKey() == null ? "" : input.channelKey().trim();
        if (!CHANNEL_KEY.matcher(channelKey).matches()) {
            throw new IllegalArgumentException("channelKey 必须为小写字母、数字与连字符（2~64 位）");
        }
        if (channelMapper.findByKey(channelKey).isPresent()) {
            throw new IllegalArgumentException("channelKey 已存在：" + channelKey);
        }
        Map<String, Object> config = new LinkedHashMap<>();
        Map<String, Object> secrets = new LinkedHashMap<>();
        applyConfig(input, type, config, secrets, true);
        Instant now = Instant.now();
        ImChannelRow row = new ImChannelRow();
        row.workspaceId = workspaceId;
        row.channelType = type;
        row.channelKey = channelKey;
        row.name = Utils.requireText(input.name(), "name", 100);
        row.defaultAgentProfileId = input.defaultAgentProfileId();
        row.configJson = Utils.stringify(config);
        row.secretEnc = secretCipher.encrypt(Utils.stringify(secrets));
        row.enabled = input.enabled() == null || input.enabled();
        row.createdBy = actorId;
        row.createdAt = now;
        row.updatedAt = now;
        channelMapper.insert(row);
        Map<String, Object> after = snapshot(row);
        after.put("id", row.id);
        AuditChanges.record(null, after);
        return toView(row);
    }

    @Override
    @Transactional
    public ChannelView update(long workspaceId, long id, ChannelInput input) {
        ImChannelRow row = channelMapper.find(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("IM 渠道不存在：" + id));
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        if (input.channelType() != null && !input.channelType().isBlank()
                && !row.channelType.equalsIgnoreCase(input.channelType().trim())) {
            throw new IllegalArgumentException("channelType 不可修改");
        }
        Map<String, Object> config = new LinkedHashMap<>();
        readObject(row.configJson).properties().forEach(entry -> config.put(entry.getKey(), entry.getValue().asText("")));
        Map<String, Object> secrets = new LinkedHashMap<>();
        readObject(secretCipher.decrypt(row.secretEnc)).properties()
                .forEach(entry -> secrets.put(entry.getKey(), entry.getValue().asText("")));
        applyConfig(input, row.channelType, config, secrets, false);
        if (input.name() != null) {
            row.name = Utils.requireText(input.name(), "name", 100);
        }
        if (input.defaultAgentProfileId() != null) {
            row.defaultAgentProfileId = input.defaultAgentProfileId();
        }
        if (input.enabled() != null) {
            row.enabled = input.enabled();
        }
        row.configJson = Utils.stringify(config);
        row.secretEnc = secretCipher.encrypt(Utils.stringify(secrets));
        row.updatedAt = Instant.now();
        channelMapper.update(row);
        Map<String, Object> after = snapshot(row);
        after.put("id", row.id);
        AuditChanges.record(null, after);
        return toView(row);
    }

    @Override
    public void delete(long workspaceId, long id) {
        ImChannelRow row = channelMapper.find(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("IM 渠道不存在：" + id));
        channelMapper.delete(id, workspaceId);
        AuditChanges.record(snapshot(row), null);
    }

    private void applyConfig(ChannelInput input, String type, Map<String, Object> config,
            Map<String, Object> secrets, boolean creating) {
        if (input.appId() != null && !input.appId().isBlank()) {
            config.put("appId", input.appId().trim());
        }
        if (input.apiBaseUrl() != null && !input.apiBaseUrl().isBlank()) {
            String base = input.apiBaseUrl().trim().replaceAll("/+$", "");
            if (!base.startsWith("http://") && !base.startsWith("https://")) {
                throw new IllegalArgumentException("apiBaseUrl 仅支持 http/https");
            }
            config.put("apiBaseUrl", base);
        }
        if (input.botName() != null) {
            config.put("botName", input.botName().trim());
        }
        if (input.groupTriggerPrefix() != null) {
            config.put("groupTriggerPrefix", input.groupTriggerPrefix().trim());
        }
        if (input.groupOwnerUserId() != null) {
            if (input.groupOwnerUserId() <= 0) {
                config.remove("groupOwnerUserId");
            } else {
                config.put("groupOwnerUserId", String.valueOf(input.groupOwnerUserId()));
            }
        }
        if ("dingtalk".equals(type)) {
            if (input.signingSecret() != null && !input.signingSecret().isBlank()) {
                secrets.put("signingSecret", input.signingSecret().trim());
            }
            if (creating && str(secrets.get("signingSecret")).isBlank()) {
                throw new IllegalArgumentException("钉钉渠道需要 signingSecret（用于回调验签）");
            }
        } else {
            if (input.appSecret() != null && !input.appSecret().isBlank()) {
                secrets.put("appSecret", input.appSecret().trim());
            }
            if (input.verificationToken() != null && !input.verificationToken().isBlank()) {
                secrets.put("verificationToken", input.verificationToken().trim());
            }
            if (input.encryptKey() != null && !input.encryptKey().isBlank()) {
                secrets.put("encryptKey", input.encryptKey().trim());
            }
            if (str(config.get("appId")).isBlank() || str(secrets.get("appSecret")).isBlank()) {
                throw new IllegalArgumentException("飞书渠道需要 appId 与 appSecret");
            }
            if (str(secrets.get("verificationToken")).isBlank() && str(secrets.get("encryptKey")).isBlank()) {
                throw new IllegalArgumentException("飞书渠道需要 verificationToken 或 encryptKey 用于回调校验");
            }
        }
    }

    private ChannelView toView(ImChannelRow row) {
        JsonNode config = readObject(row.configJson);
        Long owner = parseLongOrNull(config.path("groupOwnerUserId").asText(""));
        return new ChannelView(row.id, row.channelType, row.channelKey, row.name,
                row.defaultAgentProfileId, row.enabled == null || row.enabled,
                config.path("appId").asText(""), config.path("apiBaseUrl").asText(""),
                row.secretEnc != null && !row.secretEnc.isBlank(),
                row.createdAt, row.updatedAt,
                config.path("botName").asText(""), config.path("groupTriggerPrefix").asText(""), owner);
    }

    private static Long parseLongOrNull(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            long value = Long.parseLong(text.trim());
            return value > 0 ? value : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ---------- 公开回调 ----------

    @Override
    public String handleDingTalkCallback(String channelKey, String timestamp, String sign, String body) {
        Ctx ctx = callbackContext(channelKey, "dingtalk");
        String signingSecret = ctx.secret("signingSecret");
        if (!verifyDingTalkSign(timestamp, signingSecret, sign)) {
            throw new IllegalArgumentException("钉钉回调签名校验失败");
        }
        JsonNode root = parseJson(body);
        if (!"text".equalsIgnoreCase(root.path("msgtype").asText("")) && !root.has("text")) {
            return "{}";
        }
        String content = root.path("text").path("content").asText("");
        String externalUser = firstText(root.path("senderStaffId"), root.path("senderId"), root.path("senderNick"));
        String displayName = firstText(root.path("senderNick"), root.path("senderStaffId"), root.path("senderId"));
        String msgId = root.path("msgId").asText("");
        String webhook = root.path("sessionWebhook").asText("");
        if (externalUser.isBlank() || content.isBlank()) {
            return "{}";
        }
        String conversationType = root.path("conversationType").asText("");
        boolean group = "2".equals(conversationType) || "group".equalsIgnoreCase(conversationType);
        String conversationId = root.path("conversationId").asText("").trim();
        String text = content;
        if (group) {
            if (conversationId.isEmpty()) {
                return "{}";
            }
            if (!isDingTalkGroupAddressed(root, content, ctx.botName(), ctx.groupTriggerPrefix())) {
                return "{}";
            }
            text = stripGroupTrigger(content, ctx.botName(), ctx.groupTriggerPrefix());
            if (text.isBlank()) {
                return "{}";
            }
        }
        String dedupId = dedupId(msgId, group, ctx.channel(), conversationId, externalUser, text);
        if (!dedupId.isBlank() && inboundMapper.insertIgnore(ctx.channel().id, dedupId, Instant.now()) == 0) {
            return "{}";
        }
        final String finalText = text;
        final String groupConversationId = group ? conversationId : null;
        Thread.ofVirtual().name("im-dingtalk-" + ctx.channel().id).start(() -> {
            try {
                if (groupConversationId != null) {
                    handleGroupTextMessage(ctx, groupConversationId, externalUser, displayName, finalText, webhook);
                } else {
                    handleTextMessage(ctx, externalUser, displayName, finalText, webhook);
                }
            } catch (RuntimeException e) {
                log.warn("处理钉钉消息失败（channel={}）：{}", ctx.channel().channelKey, e.getMessage());
            }
        });
        return "{}";
    }

    @Override
    public String handleFeishuCallback(String channelKey, String timestamp, String nonce, String signature,
            String body) {
        Ctx ctx = callbackContext(channelKey, "feishu");
        String encryptKey = ctx.secret("encryptKey");
        if (!encryptKey.isBlank() && !FeishuCrypto.verify(timestamp, nonce, encryptKey, body, signature)) {
            throw new IllegalArgumentException("飞书回调签名校验失败");
        }
        JsonNode outer = parseJson(body);
        JsonNode root = outer;
        if (outer.has("encrypt") && !outer.path("encrypt").asText("").isBlank()) {
            if (encryptKey.isBlank()) {
                throw new IllegalArgumentException("飞书回调为加密报文但渠道未配置 encryptKey");
            }
            root = parseJson(FeishuCrypto.decrypt(encryptKey, outer.path("encrypt").asText("")));
        }
        String token = root.path("token").asText(root.path("header").path("token").asText(""));
        String expectedToken = ctx.secret("verificationToken");
        if (!expectedToken.isBlank() && !expectedToken.equals(token)) {
            throw new IllegalArgumentException("飞书回调 Token 校验失败");
        }
        if (root.has("challenge")) {
            return Utils.stringify(Map.of("challenge", root.path("challenge").asText("")));
        }
        String eventType = root.path("header").path("event_type").asText("");
        if ("card.action.trigger".equals(eventType)) {
            return handleFeishuCardAction(ctx, root);
        }
        if (!"im.message.receive_v1".equals(eventType)) {
            return "{}";
        }
        JsonNode event = root.path("event");
        JsonNode message = event.path("message");
        String senderType = event.path("sender").path("sender_type").asText("");
        if ("app".equalsIgnoreCase(senderType)) {
            return "{}";
        }
        String externalUser = event.path("sender").path("sender_id").path("open_id").asText("");
        if (externalUser.isBlank()) {
            externalUser = event.path("sender").path("sender_id").path("user_id").asText("");
        }
        String rawText = "";
        if ("text".equalsIgnoreCase(message.path("msg_type").asText(""))) {
            rawText = parseJson(message.path("content").asText("{}")).path("text").asText("");
        }
        String content = rawText.replaceAll("@_user_\\d+", "").trim();
        String msgId = message.path("message_id").asText("");
        boolean group = "group".equalsIgnoreCase(message.path("chat_type").asText(""));
        String chatId = message.path("chat_id").asText("").trim();
        if (externalUser.isBlank() || content.isBlank()) {
            return "{}";
        }
        if (group) {
            if (chatId.isBlank()) {
                return "{}";
            }
            if (!isFeishuGroupAddressed(message.path("mentions"), rawText, content, ctx.botName(),
                    ctx.groupTriggerPrefix())) {
                return "{}";
            }
            content = stripGroupTrigger(content, ctx.botName(), ctx.groupTriggerPrefix());
            if (content.isBlank()) {
                return "{}";
            }
        }
        String dedupId = dedupId(msgId, group, ctx.channel(), chatId, externalUser, content);
        if (!dedupId.isBlank() && inboundMapper.insertIgnore(ctx.channel().id, dedupId, Instant.now()) == 0) {
            return "{}";
        }
        final String text = content;
        final String feishuUser = externalUser;
        final String groupConversationId = group ? chatId : null;
        Thread.ofVirtual().name("im-feishu-" + ctx.channel().id).start(() -> {
            try {
                if (groupConversationId != null) {
                    handleGroupTextMessage(ctx, groupConversationId, feishuUser, feishuUser, text, null);
                } else {
                    handleTextMessage(ctx, feishuUser, feishuUser, text, null);
                }
            } catch (RuntimeException e) {
                log.warn("处理飞书消息失败（channel={}）：{}", ctx.channel().channelKey, e.getMessage());
            }
        });
        return "{}";
    }

    private String handleFeishuCardAction(Ctx ctx, JsonNode root) {
        JsonNode event = root.path("event");
        String eventId = root.path("header").path("event_id").asText("");
        String operator = firstText(event.path("operator").path("open_id"), event.path("operator").path("user_id"));
        if (operator.isBlank()) {
            return "{}";
        }
        if (!eventId.isBlank() && inboundMapper.insertIgnore(ctx.channel().id, "card:" + eventId, Instant.now()) == 0) {
            return "{}";
        }
        FeishuCardRenderer.CardAction cardAction = FeishuCardRenderer.parseAction(event.path("action").path("value"));
        if (cardAction == null) {
            return "{}";
        }
        String openChatId = event.path("context").path("open_chat_id").asText("").trim();
        boolean group = !openChatId.isBlank();
        ReplyContext reply = new ReplyContext(operator, null, group ? openChatId : null);
        if (group) {
            int limit = settingsApi.getInt(ctx.channel().workspaceId, "channels.groupRateLimitPerMinute");
            if (!rateLimiter.tryAcquire(ctx.channel().id + ":" + openChatId, limit)) {
                return "{}";
            }
        }
        String payload = cardAction.payload();
        String taskId = payload.startsWith("task:") ? payload.substring("task:".length()) : payload;
        if (taskId.isBlank()) {
            return "{}";
        }
        ImConfirmationRow row = confirmationMapper.findByTaskId(taskId).orElse(null);
        if (row == null || !ctx.channel().id.equals(row.channelId)) {
            return Utils.stringify(Map.of("toast", Map.of("type", "warning", "content", "确认单不存在或已过期")));
        }
        boolean approve = FeishuCardRenderer.isApprove(cardAction.action());
        boolean groupContext = group || (row.conversationId != null && !row.conversationId.isBlank());
        Thread.ofVirtual().name("im-feishu-card-" + row.id).start(() -> {
            try {
                String role = null;
                if (!row.externalUserId.equals(operator)) {
                    try {
                        role = resolveSender(ctx, operator, operator).role();
                    } catch (RuntimeException ignored) {
                        // 无法解析操作者身份时按非管理员处理
                    }
                }
                decideConfirmation(ctx, row, approve, operator, reply, groupContext, role, null);
            } catch (RuntimeException e) {
                log.warn("处理飞书卡片回调失败（channel={}）：{}", ctx.channel().channelKey, e.getMessage());
            }
        });
        return Utils.stringify(Map.of("toast", Map.of("type", "info", "content", "已提交确认操作")));
    }

    private static String dedupId(String msgId, boolean group, ImChannelRow channel, String conversationId,
            String externalUser, String content) {
        if (msgId != null && !msgId.isBlank()) {
            return msgId;
        }
        if (!group) {
            return "";
        }
        return Utils.sha256Hex(channel.channelKey + ":" + conversationId + ":" + externalUser + ":" + content);
    }

    static boolean isDingTalkGroupAddressed(JsonNode root, String content, String botName, String prefix) {
        if (root.path("isInAtList").asBoolean(false)) {
            return true;
        }
        String text = content == null ? "" : content.trim();
        if (prefix != null && !prefix.isBlank() && text.startsWith(prefix)) {
            return true;
        }
        return botName != null && !botName.isBlank() && text.contains("@" + botName);
    }

    static boolean isFeishuGroupAddressed(JsonNode mentions, String rawText, String strippedContent, String botName,
            String prefix) {
        if (mentions != null && mentions.isArray() && !mentions.isEmpty()) {
            if (botName == null || botName.isBlank()) {
                return true;
            }
            for (JsonNode mention : mentions) {
                String name = mention.path("name").asText("");
                if (botName.equalsIgnoreCase(name)) {
                    return true;
                }
            }
        }
        String raw = rawText == null ? "" : rawText;
        if (botName != null && !botName.isBlank() && raw.contains("@" + botName)) {
            return true;
        }
        String stripped = strippedContent == null ? "" : strippedContent.trim();
        return prefix != null && !prefix.isBlank() && stripped.startsWith(prefix);
    }

    static String stripGroupTrigger(String content, String botName, String prefix) {
        String text = content == null ? "" : content.trim();
        if (prefix != null && !prefix.isBlank() && text.startsWith(prefix)) {
            text = text.substring(prefix.length()).trim();
        }
        if (botName != null && !botName.isBlank()) {
            String mention = "@" + botName;
            if (text.startsWith(mention)) {
                text = text.substring(mention.length()).trim();
            }
        }
        text = text.replaceFirst("^(@\\S+\\s*)+", "").trim();
        return text;
    }

    static boolean verifyDingTalkSign(String timestamp, String signingSecret, String sign) {
        if (signingSecret == null || signingSecret.isBlank()) {
            return true;
        }
        if (timestamp == null || timestamp.isBlank() || sign == null || sign.isBlank()) {
            return false;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signingSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] raw = mac.doFinal((timestamp + "\n" + signingSecret).getBytes(StandardCharsets.UTF_8));
            String base64 = Base64.getEncoder().encodeToString(raw);
            String encoded = URLEncoder.encode(base64, StandardCharsets.UTF_8);
            String given = sign.trim();
            String decoded = given;
            try {
                decoded = URLDecoder.decode(given, StandardCharsets.UTF_8);
            } catch (IllegalArgumentException ignored) {
                // 保留原值比较
            }
            return given.equals(encoded) || given.equals(base64) || decoded.equals(base64);
        } catch (Exception e) {
            return false;
        }
    }

    // ---------- 单聊消息与确认 ----------

    private void handleTextMessage(Ctx ctx, String externalUser, String displayName, String content,
            String replyTarget) {
        String text = content == null ? "" : content.trim();
        if (text.isEmpty()) {
            return;
        }
        ImChannelRow channel = ctx.channel();
        String pendingKey = channel.id + ":" + externalUser;
        ImConversationRow conversation = conversationMapper.find(channel.id, externalUser).orElse(null);
        String effectiveReply = replyTarget == null || replyTarget.isBlank()
                ? (conversation == null ? null : conversation.replyTarget) : replyTarget;
        ReplyContext reply = ReplyContext.single(externalUser, effectiveReply);
        if (isResetCommand(text)) {
            pendingClarifyOptions.remove(pendingKey);
            if (conversation != null) {
                conversation.sessionId = null;
                conversation.replyTarget = effectiveReply;
                conversation.updatedAt = Instant.now();
                conversationMapper.update(conversation);
            }
            sendText(ctx, reply, "已开启新会话，请直接告诉我要做什么。");
            return;
        }
        if ("取消".equals(text)) {
            pendingClarifyOptions.remove(pendingKey);
            if (conversation != null && conversation.lastRunId != null && conversation.userId != null) {
                try {
                    chatApi.cancelRun(channel.workspaceId, conversation.userId, conversation.lastRunId);
                    sendText(ctx, reply, "已取消当前运行。");
                } catch (RuntimeException e) {
                    sendText(ctx, reply, "当前没有可取消的运行。");
                }
            } else {
                sendText(ctx, reply, "当前没有进行中的运行。");
            }
            return;
        }
        ApprovalCommand approvalCommand = ApprovalCommand.parse(text);
        if (approvalCommand != null) {
            handleApprovalCommand(ctx, reply, externalUser, displayName, approvalCommand);
            return;
        }
        Boolean decision = textDecision(text);
        if (decision != null) {
            pendingClarifyOptions.remove(pendingKey);
            ImConfirmationRow pending = confirmationMapper.findLatestPending(channel.id, externalUser).orElse(null);
            if (pending == null) {
                sendText(ctx, reply, "当前没有待确认的操作。如需开启新会话请发送「新会话」。");
            } else {
                decideConfirmation(ctx, pending, decision, externalUser, reply, false, null, null);
            }
            return;
        }
        PendingClarify pendingClarify = pendingClarifyOptions.get(pendingKey);
        if (pendingClarify != null) {
            pendingClarifyOptions.remove(pendingKey);
            text = mapClarifyReply(text, pendingClarify.options());
        }
        ExternalIdentityResolver.ResolvedUser user = resolveSender(ctx, externalUser, displayName);
        Instant now = Instant.now();
        if (conversation == null) {
            conversation = new ImConversationRow();
            conversation.workspaceId = channel.workspaceId;
            conversation.channelId = channel.id;
            conversation.externalUserId = externalUser;
            conversation.userId = user.userId();
            conversation.agentProfileId = channel.defaultAgentProfileId;
            conversation.replyTarget = effectiveReply;
            conversation.createdAt = now;
            conversation.updatedAt = now;
            conversationMapper.insert(conversation);
        } else {
            conversation.userId = user.userId();
            if (effectiveReply != null && !effectiveReply.isBlank()) {
                conversation.replyTarget = effectiveReply;
            }
        }
        RunView run;
        try {
            run = startRunWithSession(channel, conversation, user, text);
        } catch (RuntimeException e) {
            log.warn("IM 消息触发 Run 失败（channel={}）：{}", channel.channelKey, e.getMessage());
            recordAudit(channel, user, null, "channel." + channel.channelType + ".inbound",
                    "IM 渠道消息触发 Run", 500, false, e.getMessage());
            sendText(ctx, reply, "处理消息时出错：" + safeMessage(e));
            return;
        }
        conversation.lastRunId = run.id();
        conversation.updatedAt = Instant.now();
        conversationMapper.update(conversation);
        recordAudit(channel, user, run.id(), "channel." + channel.channelType + ".inbound",
                "IM 渠道消息触发 Run", 200, true, null);
        long sessionId = conversation.sessionId;
        Thread.ofVirtual().name("im-run-" + run.id())
                .start(() -> watchRun(ctx, reply, user.userId(), sessionId, run.id()));
    }

    // ---------- 群聊消息 ----------

    private void handleGroupTextMessage(Ctx ctx, String conversationId, String externalUser, String displayName,
            String content, String replyTarget) {
        String text = content == null ? "" : content.trim();
        if (text.isEmpty()) {
            return;
        }
        ImChannelRow channel = ctx.channel();
        ReplyContext reply = new ReplyContext(externalUser, replyTarget, conversationId);
        int limit = settingsApi.getInt(channel.workspaceId, "channels.groupRateLimitPerMinute");
        if (!rateLimiter.tryAcquire(channel.id + ":" + conversationId, limit)) {
            sendText(ctx, reply, "群消息发送过于频繁，请稍后再试。");
            return;
        }
        ExternalIdentityResolver.ResolvedUser actor = resolveSender(ctx, externalUser, displayName);
        String pendingKey = channel.id + ":g:" + conversationId;
        ImGroupSessionRow group = groupSessionMapper
                .find(channel.channelType, channel.channelKey, conversationId).orElse(null);
        if (isResetCommand(text)) {
            pendingClarifyOptions.remove(pendingKey);
            if (group != null) {
                group.sessionId = null;
                group.updatedAt = Instant.now();
                groupSessionMapper.update(group);
            }
            sendText(ctx, reply, "已开启新会话，请直接告诉我要做什么。");
            return;
        }
        if ("取消".equals(text)) {
            pendingClarifyOptions.remove(pendingKey);
            if (group != null && group.lastRunId != null && canControlGroup(group, externalUser, actor)) {
                try {
                    chatApi.cancelRun(channel.workspaceId, group.ownerUserId, group.lastRunId);
                    sendText(ctx, reply, "已取消当前运行。");
                } catch (RuntimeException e) {
                    sendText(ctx, reply, "当前没有可取消的运行。");
                }
            } else {
                sendText(ctx, reply, "当前没有进行中的运行。");
            }
            return;
        }
        ApprovalCommand approvalCommand = ApprovalCommand.parse(text);
        if (approvalCommand != null) {
            handleApprovalCommand(ctx, reply, externalUser, displayName, approvalCommand);
            return;
        }
        Boolean decision = textDecision(text);
        if (decision != null) {
            pendingClarifyOptions.remove(pendingKey);
            ImConfirmationRow pending = confirmationMapper
                    .findLatestPendingByConversation(channel.id, conversationId).orElse(null);
            if (pending == null) {
                sendText(ctx, reply, "当前没有待确认的操作。如需开启新会话请发送「新会话」。");
            } else {
                decideConfirmation(ctx, pending, decision, externalUser, reply, true, actor.role(), actor.userId());
            }
            return;
        }
        PendingClarify pendingClarify = pendingClarifyOptions.get(pendingKey);
        if (pendingClarify != null) {
            if (!pendingClarify.ownerExternalUser().equals(externalUser) && !isAdmin(actor)) {
                sendText(ctx, reply, "仅原提问者可回答该澄清问题。");
                return;
            }
            pendingClarifyOptions.remove(pendingKey);
            text = mapClarifyReply(text, pendingClarify.options());
        }
        Instant now = Instant.now();
        long ownerId;
        if (group == null) {
            ownerId = ctx.groupOwnerUserId() != null ? ctx.groupOwnerUserId() : actor.userId();
            ImGroupSessionRow created = new ImGroupSessionRow();
            created.workspaceId = channel.workspaceId;
            created.channelType = channel.channelType;
            created.channelKey = channel.channelKey;
            created.conversationId = conversationId;
            created.ownerUserId = ownerId;
            created.createdAt = now;
            created.updatedAt = now;
            try {
                created.sessionId = chatApi.createSession(channel.workspaceId, ownerId,
                        groupSessionTitle(channel), channel.defaultAgentProfileId).id();
                groupSessionMapper.insert(created);
                group = created;
            } catch (DuplicateKeyException duplicate) {
                group = groupSessionMapper.find(channel.channelType, channel.channelKey, conversationId)
                        .orElseThrow(() -> new IllegalStateException("群聊会话映射创建冲突"));
                ownerId = group.ownerUserId;
                if (group.sessionId == null) {
                    group.sessionId = chatApi.createSession(channel.workspaceId, ownerId,
                            groupSessionTitle(channel), channel.defaultAgentProfileId).id();
                    group.updatedAt = Instant.now();
                    groupSessionMapper.update(group);
                }
            }
        } else {
            ownerId = group.ownerUserId;
            if (group.sessionId == null) {
                group.sessionId = chatApi.createSession(channel.workspaceId, ownerId,
                        groupSessionTitle(channel), channel.defaultAgentProfileId).id();
                group.updatedAt = Instant.now();
                groupSessionMapper.update(group);
            }
        }
        long sessionId = group.sessionId;
        RunView run;
        try {
            run = startGroupRun(channel, group, ownerId, sessionId, text);
        } catch (RuntimeException e) {
            log.warn("群聊消息触发 Run 失败（channel={}）：{}", channel.channelKey, e.getMessage());
            recordAudit(channel, actor, null, "channel." + channel.channelType + ".group.inbound",
                    "IM 渠道群聊消息触发 Run", 500, false, e.getMessage());
            sendText(ctx, reply, "处理消息时出错：" + safeMessage(e));
            return;
        }
        group.lastRunId = run.id();
        group.lastTriggerExternalUserId = externalUser;
        group.updatedAt = Instant.now();
        groupSessionMapper.update(group);
        recordAudit(channel, actor, run.id(), "channel." + channel.channelType + ".group.inbound",
                "IM 渠道群聊消息触发 Run", 200, true, null);
        long finalSessionId = group.sessionId;
        long finalOwnerId = ownerId;
        Thread.ofVirtual().name("im-group-run-" + run.id())
                .start(() -> watchRun(ctx, reply, finalOwnerId, finalSessionId, run.id()));
    }

    private RunView startGroupRun(ImChannelRow channel, ImGroupSessionRow group, long ownerId, long sessionId,
            String text) {
        try {
            return triggerDispatch.startRun(channel.workspaceId, ownerId, sessionId, text, channel.channelType);
        } catch (NotFoundException e) {
            long recreated = chatApi.createSession(channel.workspaceId, ownerId, groupSessionTitle(channel),
                    channel.defaultAgentProfileId).id();
            group.sessionId = recreated;
            group.updatedAt = Instant.now();
            groupSessionMapper.update(group);
            return triggerDispatch.startRun(channel.workspaceId, ownerId, recreated, text, channel.channelType);
        }
    }

    private static String groupSessionTitle(ImChannelRow channel) {
        return Utils.truncate("群聊会话·" + channel.name, 200);
    }

    private static boolean canControlGroup(ImGroupSessionRow group, String externalUser,
            ExternalIdentityResolver.ResolvedUser actor) {
        return externalUser.equals(group.lastTriggerExternalUserId) || isAdmin(actor);
    }

    private static boolean isAdmin(ExternalIdentityResolver.ResolvedUser actor) {
        return actor != null && "ADMIN".equalsIgnoreCase(actor.role());
    }

    private ExternalIdentityResolver.ResolvedUser resolveSender(Ctx ctx, String externalUser, String displayName) {
        ImChannelRow channel = ctx.channel();
        String issuer = "feishu".equals(channel.channelType) && !ctx.appId().isBlank()
                ? ctx.appId() : channel.channelKey;
        return identityResolver.resolve(channel.workspaceId, channel.channelType, issuer, externalUser, null,
                displayName == null || displayName.isBlank() ? externalUser : displayName, externalUser, true);
    }

    // ---------- 审批指令 ----------

    private void handleApprovalCommand(Ctx ctx, ReplyContext reply, String externalUser, String displayName,
            ApprovalCommand command) {
        ImChannelRow channel = ctx.channel();
        if (!settingsApi.isFeatureEnabled(channel.workspaceId, "workflow")) {
            sendText(ctx, reply, "工作流模块未启用，无法处理审批指令。");
            return;
        }
        WorkflowApi workflow = workflowApi.getIfAvailable();
        if (workflow == null) {
            sendText(ctx, reply, "工作流模块未启用，无法处理审批指令。");
            return;
        }
        ExternalIdentityResolver.ResolvedUser actor;
        try {
            actor = resolveSender(ctx, externalUser, displayName);
        } catch (RuntimeException e) {
            sendText(ctx, reply, "无法识别你的成员身份，审批指令未执行。");
            return;
        }
        long runId = command.runId();
        try {
            WorkflowApi.WorkflowRunView run = workflow.getRun(channel.workspaceId, runId);
            if (!"WAITING_APPROVAL".equals(run.status()) || run.currentStepIndex() < 0) {
                sendText(ctx, reply, "运行 #" + runId + " 当前没有等待审批的步骤。");
                return;
            }
            int stepIndex = run.currentStepIndex();
            String stepName = run.steps().stream().filter(step -> step.index() == stepIndex)
                    .map(WorkflowApi.RunStepView::name).findFirst().orElse("步骤 " + (stepIndex + 1));
            if (command.action() == ApprovalCommand.Action.TRANSFER) {
                workflow.transferStep(channel.workspaceId, actor.userId(), runId, stepIndex, command.toUserId(),
                        command.comment());
                sendText(ctx, reply, "已将运行 #" + runId + " 的审批转交给用户 " + command.toUserId() + "。");
            } else if (command.action() == ApprovalCommand.Action.APPROVE) {
                WorkflowApi.WorkflowRunView updated = workflow.decideStep(channel.workspaceId, actor.userId(),
                        runId, stepIndex, true, command.comment());
                String suffix = "COMPLETED".equals(updated.status()) ? "，审批已通过。"
                        : "WAITING_APPROVAL".equals(updated.status()) ? "，等待其他审批人。" : "。";
                sendText(ctx, reply, "已同意运行 #" + runId + " 的步骤「" + stepName + "」" + suffix);
            } else {
                workflow.decideStep(channel.workspaceId, actor.userId(), runId, stepIndex, false,
                        command.comment());
                sendText(ctx, reply, "已拒绝运行 #" + runId + " 的步骤「" + stepName + "」。");
            }
        } catch (AccessDeniedException e) {
            sendText(ctx, reply, "无权审批运行 #" + runId + "：" + safeMessage(e));
        } catch (NotFoundException e) {
            sendText(ctx, reply, "工作流运行不存在：" + runId);
        } catch (RuntimeException e) {
            sendText(ctx, reply, "审批指令执行失败：" + safeMessage(e));
        }
    }

    private RunView startRunWithSession(ImChannelRow channel, ImConversationRow conversation,
            ExternalIdentityResolver.ResolvedUser user, String text) {
        Long sessionId = conversation.sessionId;
        if (sessionId == null) {
            sessionId = createConversationSession(channel, conversation, user);
        }
        try {
            return triggerDispatch.startRun(channel.workspaceId, user.userId(), sessionId, text,
                    channel.channelType);
        } catch (NotFoundException e) {
            sessionId = createConversationSession(channel, conversation, user);
            return triggerDispatch.startRun(channel.workspaceId, user.userId(), sessionId, text,
                    channel.channelType);
        }
    }

    private Long createConversationSession(ImChannelRow channel, ImConversationRow conversation,
            ExternalIdentityResolver.ResolvedUser user) {
        Long sessionId = chatApi.createSession(channel.workspaceId, user.userId(),
                "dingtalk".equals(channel.channelType) ? "钉钉会话" : "飞书会话",
                channel.defaultAgentProfileId).id();
        conversation.sessionId = sessionId;
        conversation.userId = user.userId();
        conversation.updatedAt = Instant.now();
        conversationMapper.update(conversation);
        return sessionId;
    }

    private void watchRun(Ctx ctx, ReplyContext reply, long runUserId, long sessionId, long runId) {
        AtomicBoolean finalSent = new AtomicBoolean(false);
        AtomicReference<RunSubscription> subscription = new AtomicReference<>();
        AtomicReference<PendingClarifyCall> clarifyCall = new AtomicReference<>();
        try {
            RunSubscription sub = chatApi.subscribeRun(ctx.channel().workspaceId, runUserId, runId, 0,
                    event -> onRunEvent(ctx, reply, runUserId, sessionId, runId, event,
                            finalSent, subscription, clarifyCall));
            subscription.set(sub);
        } catch (RuntimeException e) {
            log.debug("订阅 IM Run 事件失败（run={}）：{}", runId, e.getMessage());
        }
        // 运行可能在订阅建立前就已结束（极快完成），此时事件回放可能为空，兜底查询终态并回发最终消息。
        try {
            RunView current = chatApi.getRun(ctx.channel().workspaceId, runUserId, runId);
            if ("COMPLETED".equals(current.status()) && finalSent.compareAndSet(false, true)) {
                String text = lastAssistantMessage(ctx.channel().workspaceId, runUserId, sessionId, runId);
                if (text != null && !text.isBlank()) {
                    Thread.ofVirtual().name("im-reply-" + runId)
                            .start(() -> sendText(ctx, reply, text));
                }
            } else if ("FAILED".equals(current.status()) && finalSent.compareAndSet(false, true)) {
                Thread.ofVirtual().name("im-reply-" + runId).start(() -> sendText(ctx, reply,
                        "运行失败，请稍后重试或在管理端查看运行记录。"));
            }
        } catch (RuntimeException e) {
            log.debug("检查 IM Run 终态失败（run={}）：{}", runId, e.getMessage());
        }
    }

    private String lastAssistantMessage(long workspaceId, long userId, long sessionId, long runId) {
        try {
            List<io.github.xiaou61.plugento.kernel.api.chat.MessageView> messages =
                    chatApi.getSession(workspaceId, userId, sessionId).messages();
            for (int i = messages.size() - 1; i >= 0; i--) {
                var message = messages.get(i);
                if ("ASSISTANT".equals(message.role()) && (message.runId() == null || message.runId() == runId)) {
                    return message.content();
                }
            }
            for (int i = messages.size() - 1; i >= 0; i--) {
                if ("ASSISTANT".equals(messages.get(i).role())) {
                    return messages.get(i).content();
                }
            }
        } catch (RuntimeException e) {
            log.debug("读取 IM 会话输出失败（session={}）：{}", sessionId, e.getMessage());
        }
        return "";
    }

    private void onRunEvent(Ctx ctx, ReplyContext reply, long runUserId, long sessionId, long runId,
            RunStreamEvent event, AtomicBoolean finalSent, AtomicReference<RunSubscription> subscription,
            AtomicReference<PendingClarifyCall> clarifyCall) {
        Map<String, Object> data = event.data() == null ? Map.of() : event.data();
        switch (event.type()) {
            case "tool.started" -> {
                if (TOOL_ASK_USER_QUESTION.equals(String.valueOf(data.getOrDefault("toolName", "")))) {
                    clarifyCall.set(new PendingClarifyCall(asLong(data.get("stepId")),
                            String.valueOf(data.getOrDefault("argumentsJson", ""))));
                }
            }
            case "tool.finished" -> {
                PendingClarifyCall call = clarifyCall.getAndSet(null);
                if (call != null && call.stepId() == asLong(data.get("stepId"))
                        && !Boolean.TRUE.equals(data.get("error"))) {
                    List<String> labels = new ArrayList<>();
                    String text = formatClarifyQuestions(call.argumentsJson(), labels);
                    if (!text.isEmpty()) {
                        if (!labels.isEmpty()) {
                            pendingClarifyOptions.put(clarifyKey(ctx, reply),
                                    new PendingClarify(List.copyOf(labels), reply.externalUser()));
                        }
                        sendText(ctx, reply, text);
                    }
                }
            }
            case "confirmation.required" -> {
                long stepId = asLong(data.get("stepId"));
                String toolName = String.valueOf(data.getOrDefault("toolName", "工具"));
                String argumentsPreview = maskAndTruncate(String.valueOf(data.getOrDefault("argumentsJson", "{}")));
                ImConfirmationRow row = new ImConfirmationRow();
                row.taskId = "cf_" + UUID.randomUUID().toString().replace("-", "");
                row.channelId = ctx.channel().id;
                row.workspaceId = ctx.channel().workspaceId;
                row.userId = runUserId;
                row.externalUserId = reply.externalUser();
                row.conversationId = reply.group() ? reply.groupConversationId() : null;
                row.sessionId = sessionId;
                row.runId = runId;
                row.stepId = stepId;
                row.toolName = toolName.length() > 255 ? toolName.substring(0, 255) : toolName;
                row.argumentsPreview = argumentsPreview;
                row.status = "PENDING";
                long timeoutSeconds = settingsApi.getInt(ctx.channel().workspaceId, "channels.confirmTimeoutSeconds");
                row.expiresAt = Instant.now().plusSeconds(timeoutSeconds);
                row.createdAt = Instant.now();
                confirmationMapper.insert(row);
                ChannelCard card = ChannelCard.confirmation(row.taskId, row.toolName, row.argumentsPreview);
                Thread.ofVirtual().name("im-confirm-" + row.id).start(() -> sendCard(ctx, reply, card));
            }
            case "message.done" -> {
                Object text = data.get("text");
                if (text != null && !String.valueOf(text).isBlank()) {
                    String body = String.valueOf(text);
                    if (finalSent.compareAndSet(false, true)) {
                        Thread.ofVirtual().name("im-reply-" + runId)
                                .start(() -> sendText(ctx, reply, body));
                    }
                }
            }
            case "run.finished" -> {
                confirmationMapper.closePendingByRun(runId, "CANCELLED", Instant.now());
                String status = String.valueOf(data.getOrDefault("status", ""));
                if (!"COMPLETED".equals(status) && finalSent.compareAndSet(false, true)) {
                    String message = switch (status) {
                        case "CANCELLED" -> "运行已取消。";
                        case "FAILED" -> "运行失败，请稍后重试或在管理端查看运行记录。";
                        default -> "运行已结束（" + status + "）。";
                    };
                    Thread.ofVirtual().name("im-reply-" + runId)
                            .start(() -> sendText(ctx, reply, message));
                }
                RunSubscription sub = subscription.get();
                if (sub != null) {
                    try {
                        sub.close();
                    } catch (RuntimeException ignored) {
                        // 订阅关闭失败不影响结果
                    }
                }
            }
            default -> {
                // 其余事件不推送
            }
        }
    }

    private static String clarifyKey(Ctx ctx, ReplyContext reply) {
        return reply.group() ? ctx.channel().id + ":g:" + reply.groupConversationId()
                : ctx.channel().id + ":" + reply.externalUser();
    }

    private record PendingClarifyCall(long stepId, String argumentsJson) {}

    private record PendingClarify(List<String> options, String ownerExternalUser) {}

    private record ReplyContext(String externalUser, String replyTarget, String groupConversationId) {
        static ReplyContext single(String externalUser, String replyTarget) {
            return new ReplyContext(externalUser, replyTarget, null);
        }

        boolean group() {
            return groupConversationId != null && !groupConversationId.isBlank();
        }
    }

    static String formatClarifyQuestions(String argumentsJson, List<String> optionLabelsOut) {
        try {
            JsonNode root = Utils.jsonMapper().readTree(argumentsJson == null || argumentsJson.isBlank()
                    ? "{}" : argumentsJson);
            JsonNode questions = root == null ? null : root.get("questions");
            if (questions == null || !questions.isArray() || questions.isEmpty() || questions.size() > 3) {
                return "";
            }
            boolean multiple = questions.size() > 1;
            StringBuilder out = new StringBuilder("【需要你的确认】\n");
            int number = 1;
            int index = 0;
            for (JsonNode item : questions) {
                index++;
                if (item == null || !item.isObject()) {
                    return "";
                }
                String question = nodeText(item.get("question"));
                if (question.isEmpty()) {
                    return "";
                }
                if (index > 1) {
                    out.append('\n');
                }
                if (multiple) {
                    out.append("第 ").append(index).append(" 问：");
                }
                String header = nodeText(item.get("header"));
                if (!header.isEmpty()) {
                    out.append("【").append(header).append("】");
                }
                out.append(question).append('\n');
                JsonNode options = item.get("options");
                if (options != null && options.isArray()) {
                    for (JsonNode option : options) {
                        if (option == null || !option.isObject()) {
                            continue;
                        }
                        String label = nodeText(option.get("label"));
                        if (label.isEmpty()) {
                            continue;
                        }
                        optionLabelsOut.add(label);
                        out.append(number++).append(". ").append(label);
                        String description = nodeText(option.get("description"));
                        if (!description.isEmpty()) {
                            out.append("（").append(description).append("）");
                        }
                        out.append('\n');
                    }
                }
            }
            out.append("请直接回复选项编号或输入你的回答。");
            return out.toString();
        } catch (Exception e) {
            return "";
        }
    }

    static String mapClarifyReply(String text, List<String> labels) {
        List<String> picked = new ArrayList<>();
        for (String token : text.split("[,，、\\s]+")) {
            if (token.isEmpty()) {
                continue;
            }
            int index;
            try {
                index = Integer.parseInt(token) - 1;
            } catch (NumberFormatException e) {
                return text;
            }
            if (index < 0 || index >= labels.size()) {
                return text;
            }
            String label = labels.get(index);
            if (!picked.contains(label)) {
                picked.add(label);
            }
        }
        return picked.isEmpty() ? text : String.join("、", picked);
    }

    private void decideConfirmation(Ctx ctx, ImConfirmationRow row, boolean approve, String externalUser,
            ReplyContext reply, boolean group, String actorRole, Long actorUserId) {
        if (!row.externalUserId.equals(externalUser)) {
            if (!(group && "ADMIN".equalsIgnoreCase(actorRole))) {
                sendText(ctx, reply, "无权操作该确认：只有发起该任务的成员可以确认。");
                return;
            }
        }
        Instant now = Instant.now();
        boolean expired = row.expiresAt != null && row.expiresAt.isBefore(now);
        boolean finalApprove = approve && !expired;
        String status = expired ? "EXPIRED" : (approve ? "APPROVED" : "REJECTED");
        if (confirmationMapper.decide(row.id, status, now) == 0) {
            sendText(ctx, reply, "该确认已处理或已过期，无需重复操作。");
            return;
        }
        try {
            chatApi.confirmRun(row.workspaceId, row.userId, row.runId, row.stepId, finalApprove);
        } catch (RuntimeException e) {
            log.warn("IM 确认回写失败（run={} step={}）：{}", row.runId, row.stepId, e.getMessage());
        }
        long auditUserId = actorUserId != null ? actorUserId : row.userId;
        AuditLogApi.AuditLogEntry entry = new AuditLogApi.AuditLogEntry(row.workspaceId, auditUserId,
                "channel:" + externalUser, externalUser, "MEMBER", "channel." + ctx.channel().channelType + ".confirm",
                "IM 渠道确认工具执行", "POST", callbackPath(ctx.channel()), "im-channel",
                String.valueOf(ctx.channel().id), 200, true, null, null, null, null, null);
        auditLogApi.record(entry);
        String text = expired ? "该确认已超时，已按拒绝处理。"
                : finalApprove ? "已同意执行「" + row.toolName + "」，执行完成后会把结果发给你。"
                        : "已拒绝「" + row.toolName + "」，不会执行该操作。";
        sendText(ctx, reply, text);
    }

    /** 过期确认由后台扫描器自动按拒绝处理并通知用户。 */
    public void expirePending(Instant now) {
        for (ImConfirmationRow row : confirmationMapper.listExpired(now)) {
            if (confirmationMapper.decide(row.id, "EXPIRED", now) == 0) {
                continue;
            }
            try {
                chatApi.confirmRun(row.workspaceId, row.userId, row.runId, row.stepId, false);
            } catch (RuntimeException e) {
                log.debug("过期 IM 确认回写失败（run={}）：{}", row.runId, e.getMessage());
            }
            try {
                ImChannelRow channel = channelMapper.find(row.channelId, row.workspaceId).orElse(null);
                if (channel != null && channel.enabled != null && channel.enabled) {
                    Ctx ctx = ctxFor(channel);
                    ReplyContext reply = row.conversationId != null && !row.conversationId.isBlank()
                            ? new ReplyContext(row.externalUserId, null, row.conversationId)
                            : ReplyContext.single(row.externalUserId, null);
                    sendText(ctx, reply, "「" + row.toolName + "」确认已超时，已按拒绝处理。");
                }
            } catch (RuntimeException e) {
                log.debug("发送 IM 确认超时通知失败（run={}）：{}", row.runId, e.getMessage());
            }
        }
    }

    private void sendText(Ctx ctx, ReplyContext reply, String text) {
        try {
            if ("dingtalk".equals(ctx.channel().channelType)) {
                String webhook = reply.replyTarget();
                if (webhook == null || webhook.isBlank()) {
                    ImConversationRow conv = conversationMapper.find(ctx.channel().id, reply.externalUser()).orElse(null);
                    webhook = conv == null ? null : conv.replyTarget;
                }
                if (webhook == null || webhook.isBlank()) {
                    log.warn("钉钉渠道缺少会话 Webhook，忽略回复（channel={} user={}）",
                            ctx.channel().channelKey, reply.externalUser());
                    return;
                }
                replyClient.sendDingTalk(webhook, text);
            } else if (reply.group()) {
                replyClient.sendFeishuMessage(ctx.appId(), ctx.apiBaseUrl(), ctx.secret("appSecret"), "chat_id",
                        reply.groupConversationId(), "text",
                        Utils.stringify(Map.of("text", Utils.oneLine(text, 3000))));
            } else {
                replyClient.sendFeishu(ctx.appId(), ctx.apiBaseUrl(), ctx.secret("appSecret"), reply.externalUser(),
                        text);
            }
        } catch (RuntimeException e) {
            log.warn("发送 IM 消息失败（channel={} user={}）：{}",
                    ctx.channel().channelKey, reply.externalUser(), e.getMessage());
        }
    }

    private void sendCard(Ctx ctx, ReplyContext reply, ChannelCard card) {
        if (!"feishu".equals(ctx.channel().channelType)) {
            sendText(ctx, reply, card.toPlainText());
            return;
        }
        try {
            Map<String, Object> interactive = FeishuCardRenderer.renderInteractive(card);
            if (reply.group()) {
                replyClient.sendFeishuCard(ctx.appId(), ctx.apiBaseUrl(), ctx.secret("appSecret"), "chat_id",
                        reply.groupConversationId(), interactive);
            } else {
                replyClient.sendFeishuCard(ctx.appId(), ctx.apiBaseUrl(), ctx.secret("appSecret"), "open_id",
                        reply.externalUser(), interactive);
            }
        } catch (RuntimeException e) {
            log.warn("发送飞书交互卡片失败，降级为文本（channel={}）：{}", ctx.channel().channelKey, e.getMessage());
            sendText(ctx, reply, card.toPlainText());
        }
    }

    @Override
    public void pushText(long workspaceId, String channelKey, String externalUserId, String content) {
        String user = externalUserId == null ? "" : externalUserId.trim();
        if (user.isEmpty() || user.length() > 128) {
            throw new IllegalArgumentException("externalUserId 不能为空且不超过 128 字符");
        }
        String text = content == null ? "" : content.trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("content 不能为空");
        }
        ImChannelRow row = channelKey == null ? null : channelMapper.findByKey(channelKey).orElse(null);
        if (row == null || row.enabled == null || !row.enabled || row.workspaceId == null
                || row.workspaceId != workspaceId) {
            throw new NotFoundException("IM 渠道不存在或已停用");
        }
        if (!settingsApi.isFeatureEnabled(workspaceId, "im-channel")) {
            throw new NotFoundException("IM 渠道模块未启用");
        }
        Ctx ctx = ctxFor(row);
        if ("dingtalk".equals(row.channelType)) {
            ImConversationRow conv = conversationMapper.find(row.id, user).orElse(null);
            String webhook = conv == null ? null : conv.replyTarget;
            if (webhook == null || webhook.isBlank()) {
                throw new IllegalStateException("钉钉渠道缺少会话 Webhook（用户需先与该机器人会话一次）");
            }
            replyClient.sendDingTalk(webhook, text);
        } else {
            replyClient.sendFeishu(ctx.appId(), ctx.apiBaseUrl(), ctx.secret("appSecret"), user, text);
        }
    }

    // ---------- 上下文与审计 ----------

    private record Ctx(ImChannelRow channel, JsonNode config, JsonNode secrets) {
        String appId() {
            return config.path("appId").asText("");
        }

        String apiBaseUrl() {
            return config.path("apiBaseUrl").asText("");
        }

        String botName() {
            return config.path("botName").asText("");
        }

        String groupTriggerPrefix() {
            return config.path("groupTriggerPrefix").asText("");
        }

        Long groupOwnerUserId() {
            return parseLongOrNull(config.path("groupOwnerUserId").asText(""));
        }

        String secret(String key) {
            return secrets.path(key).asText("");
        }
    }

    private Ctx callbackContext(String channelKey, String type) {
        ImChannelRow row = channelKey == null ? null : channelMapper.findByKey(channelKey).orElse(null);
        if (row == null || row.enabled == null || !row.enabled || !type.equals(row.channelType)) {
            throw new NotFoundException("IM 渠道不存在或已停用");
        }
        if (!settingsApi.isFeatureEnabled(row.workspaceId, "im-channel")) {
            throw new NotFoundException("IM 渠道模块未启用");
        }
        return ctxFor(row);
    }

    private Ctx ctxFor(ImChannelRow row) {
        return new Ctx(row, readObject(row.configJson),
                readObject(row.secretEnc == null || row.secretEnc.isBlank() ? "{}" : secretCipher.decrypt(row.secretEnc)));
    }

    private static String callbackPath(ImChannelRow row) {
        return "/api/v1/channels/" + row.channelType + "/" + row.channelKey + "/callback";
    }

    private void recordAudit(ImChannelRow channel, ExternalIdentityResolver.ResolvedUser user, Long runId,
            String action, String description, int statusCode, boolean success, String errorMessage) {
        AuditLogApi.AuditLogEntry entry = new AuditLogApi.AuditLogEntry(channel.workspaceId, user.userId(),
                user.username(), user.displayName(), user.role(), action, description, "POST",
                callbackPath(channel), "im-channel", String.valueOf(channel.id), statusCode, success,
                errorMessage == null ? null : safeMessage(new RuntimeException(errorMessage)),
                runId == null ? null : Utils.stringify(Map.of("runId", runId)), null, null, null);
        try {
            auditLogApi.record(entry);
        } catch (RuntimeException e) {
            log.debug("记录 IM 渠道审计失败：{}", e.getMessage());
        }
    }

    private static Map<String, Object> snapshot(ImChannelRow row) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("channelType", row.channelType);
        snap.put("channelKey", row.channelKey);
        snap.put("name", row.name);
        snap.put("defaultAgentProfileId", row.defaultAgentProfileId);
        snap.put("enabled", row.enabled);
        return snap;
    }

    private static JsonNode readObject(String json) {
        try {
            JsonNode node = Utils.jsonMapper().readTree(json == null || json.isBlank() ? "{}" : json);
            return node != null && node.isObject() ? node : Utils.jsonMapper().createObjectNode();
        } catch (Exception e) {
            return Utils.jsonMapper().createObjectNode();
        }
    }

    private static JsonNode parseJson(String json) {
        try {
            JsonNode node = Utils.jsonMapper().readTree(json == null || json.isBlank() ? "{}" : json);
            if (node == null || !node.isObject()) {
                throw new IllegalArgumentException("回调报文不是合法 JSON 对象");
            }
            return node;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("回调报文不是合法 JSON");
        }
    }

    private static String normalizeType(String type) {
        String value = type == null ? "" : type.trim().toLowerCase(Locale.ROOT);
        if (!TYPES.contains(value)) {
            throw new IllegalArgumentException("channelType 仅支持 dingtalk 或 feishu");
        }
        return value;
    }

    private static String firstText(JsonNode... nodes) {
        for (JsonNode node : nodes) {
            if (node != null && node.isValueNode()) {
                String text = node.asText("").trim();
                if (!text.isEmpty()) {
                    return text;
                }
            }
        }
        return "";
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static String nodeText(JsonNode node) {
        return node != null && node.isTextual() ? node.asText().trim() : "";
    }

    private static boolean isResetCommand(String text) {
        return "/reset".equalsIgnoreCase(text) || "新会话".equals(text);
    }

    private static Boolean textDecision(String text) {
        return switch (text) {
            case "同意", "同意执行", "approve" -> Boolean.TRUE;
            case "拒绝", "reject" -> Boolean.FALSE;
            default -> null;
        };
    }

    private static String maskAndTruncate(String json) {
        String masked = SECRET_JSON.matcher(json == null ? "{}" : json).replaceAll("$1******$2");
        return masked.length() <= 600 ? masked : masked.substring(0, 600) + "…";
    }

    private static long asLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String safeMessage(RuntimeException e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }
}
