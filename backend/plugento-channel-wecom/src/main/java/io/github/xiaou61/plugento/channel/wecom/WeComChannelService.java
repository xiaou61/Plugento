package io.github.xiaou61.plugento.channel.wecom;

import io.github.xiaou61.plugento.channel.wecom.persistence.ChannelConfirmationMapper;
import io.github.xiaou61.plugento.channel.wecom.persistence.ChannelConfirmationRow;
import io.github.xiaou61.plugento.channel.wecom.persistence.ChannelConversationMapper;
import io.github.xiaou61.plugento.channel.wecom.persistence.ChannelConversationRow;
import io.github.xiaou61.plugento.channel.wecom.persistence.ChannelGroupSessionMapper;
import io.github.xiaou61.plugento.channel.wecom.persistence.ChannelGroupSessionRow;
import io.github.xiaou61.plugento.channel.wecom.persistence.ChannelInboundMapper;
import io.github.xiaou61.plugento.channel.wecom.persistence.WeComChannelMapper;
import io.github.xiaou61.plugento.channel.wecom.persistence.WeComChannelRow;
import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.admin.AuditLogApi;
import io.github.xiaou61.plugento.kernel.api.channel.ChannelCard;
import io.github.xiaou61.plugento.kernel.api.channel.GroupRateLimiter;
import io.github.xiaou61.plugento.kernel.api.channel.WeComChannelApi;
import io.github.xiaou61.plugento.kernel.api.chat.AccessDeniedException;
import io.github.xiaou61.plugento.kernel.api.chat.ChatApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.chat.RunStreamEvent;
import io.github.xiaou61.plugento.kernel.api.chat.RunSubscription;
import io.github.xiaou61.plugento.kernel.api.chat.RunView;
import io.github.xiaou61.plugento.kernel.api.identity.ExternalIdentityResolver;
import io.github.xiaou61.plugento.kernel.api.identity.WeComCredentialProvider;
import io.github.xiaou61.plugento.kernel.api.security.SecretCipher;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.api.trigger.TriggerDispatchApi;
import io.github.xiaou61.plugento.kernel.api.workflow.ApprovalCommand;
import io.github.xiaou61.plugento.kernel.api.workflow.WorkflowApi;
import java.io.StringReader;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import tools.jackson.databind.JsonNode;

/** 企业微信双向渠道：自建应用回调（验签/解密/去重）、单聊与群聊 @ 触发 Run、互动卡片确认、审批指令与结果回发。 */
@Service
public class WeComChannelService implements WeComChannelApi {

    private static final Logger log = LoggerFactory.getLogger(WeComChannelService.class);
    private static final Pattern CHANNEL_KEY = Pattern.compile("^[a-z0-9][a-z0-9-]{1,63}$");
    private static final Pattern SECRET_JSON = Pattern.compile(
            "(?i)(\"(?:apiKey|api_key|token|password|secret|authorization|accessToken)\"\\s*:\\s*\")[^\"]*(\")");
    private static final String TOOL_ASK_USER_QUESTION = "ask_user_question";

    private final WeComChannelMapper channelMapper;
    private final ChannelConversationMapper conversationMapper;
    private final ChannelInboundMapper inboundMapper;
    private final ChannelConfirmationMapper confirmationMapper;
    private final ChannelGroupSessionMapper groupSessionMapper;
    private final WeComCredentialProvider credentialProvider;
    private final ExternalIdentityResolver identityResolver;
    private final ChatApi chatApi;
    private final AuditLogApi auditLogApi;
    private final SecretCipher secretCipher;
    private final PlatformSettingsApi settingsApi;
    private final TriggerDispatchApi triggerDispatch;
    private final ObjectProvider<WorkflowApi> workflowApi;
    private final WeComClient client = new WeComClient();
    private final GroupRateLimiter rateLimiter = new GroupRateLimiter();
    /** 待编号回选的澄清选项（key=渠道id:外部用户 或 渠道id:g:群会话）；单实例内存态，用户下一条文本即消费清除。 */
    private final Map<String, PendingClarify> pendingClarifyOptions = new ConcurrentHashMap<>();

    public WeComChannelService(WeComChannelMapper channelMapper, ChannelConversationMapper conversationMapper,
            ChannelInboundMapper inboundMapper, ChannelConfirmationMapper confirmationMapper,
            ChannelGroupSessionMapper groupSessionMapper, WeComCredentialProvider credentialProvider,
            ExternalIdentityResolver identityResolver, ChatApi chatApi, AuditLogApi auditLogApi,
            SecretCipher secretCipher, PlatformSettingsApi settingsApi, TriggerDispatchApi triggerDispatch,
            ObjectProvider<WorkflowApi> workflowApi) {
        this.channelMapper = channelMapper;
        this.conversationMapper = conversationMapper;
        this.inboundMapper = inboundMapper;
        this.confirmationMapper = confirmationMapper;
        this.groupSessionMapper = groupSessionMapper;
        this.credentialProvider = credentialProvider;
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
        String channelKey = input.channelKey() == null ? "" : input.channelKey().trim();
        if (!CHANNEL_KEY.matcher(channelKey).matches()) {
            throw new IllegalArgumentException("channelKey 必须为小写字母、数字与连字符（2~64 位）");
        }
        if (channelMapper.findByKey(channelKey).isPresent()) {
            throw new IllegalArgumentException("channelKey 已存在：" + channelKey);
        }
        if (input.providerId() == null) {
            throw new IllegalArgumentException("providerId 不能为空（需选择企业微信类型的身份提供方）");
        }
        WeComCredentialProvider.Credentials creds = credentialProvider
                .wecomCredentials(input.providerId(), workspaceId);
        String name = requireText(input.name(), "name", 100);
        String callbackToken = requireText(input.callbackToken(), "callbackToken", 128);
        String encodingAesKey = requireText(input.encodingAesKey(), "encodingAesKey", 64);
        validateAesKey(callbackToken, encodingAesKey, creds.corpId());

        Instant now = Instant.now();
        WeComChannelRow row = new WeComChannelRow();
        row.workspaceId = workspaceId;
        row.channelKey = channelKey;
        row.name = name;
        row.providerId = input.providerId();
        row.defaultAgentProfileId = input.defaultAgentProfileId();
        Map<String, Object> config = new LinkedHashMap<>();
        applyConfig(input, config);
        row.configJson = Utils.stringify(config);
        row.callbackTokenEnc = secretCipher.encrypt(callbackToken);
        row.encodingAesKeyEnc = secretCipher.encrypt(encodingAesKey);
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
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        WeComChannelRow row = channelMapper.find(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("企业微信渠道不存在：" + id));
        Map<String, Object> before = snapshot(row);
        if (input.name() != null) {
            row.name = requireText(input.name(), "name", 100);
        }
        if (input.providerId() != null) {
            row.providerId = input.providerId();
        }
        WeComCredentialProvider.Credentials creds = credentialProvider.wecomCredentials(row.providerId, workspaceId);
        if (input.defaultAgentProfileId() != null) {
            row.defaultAgentProfileId = input.defaultAgentProfileId();
        }
        if (input.enabled() != null) {
            row.enabled = input.enabled();
        }
        if (input.botName() != null || input.groupTriggerPrefix() != null || input.groupOwnerUserId() != null) {
            Map<String, Object> config = readObjectMap(row.configJson);
            applyConfig(input, config);
            row.configJson = Utils.stringify(config);
        }
        if (input.callbackToken() != null && !input.callbackToken().isBlank()) {
            row.callbackTokenEnc = secretCipher.encrypt(input.callbackToken().trim());
        }
        if (input.encodingAesKey() != null && !input.encodingAesKey().isBlank()) {
            row.encodingAesKeyEnc = secretCipher.encrypt(input.encodingAesKey().trim());
        }
        validateAesKey(secretCipher.decrypt(row.callbackTokenEnc), secretCipher.decrypt(row.encodingAesKeyEnc),
                creds.corpId());
        row.updatedAt = Instant.now();
        channelMapper.update(row);
        AuditChanges.record(before, snapshot(row));
        return toView(row);
    }

    @Override
    @Transactional
    public void delete(long workspaceId, long id) {
        WeComChannelRow row = channelMapper.find(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("企业微信渠道不存在：" + id));
        channelMapper.delete(id, workspaceId);
        AuditChanges.record(snapshot(row), null);
    }

    private static void applyConfig(ChannelInput input, Map<String, Object> config) {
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
    }

    // ---------- 公开回调 ----------

    @Override
    public String verifyCallback(String channelKey, String msgSignature, String timestamp, String nonce,
            String echostr) {
        CallbackContext ctx = callbackContext(channelKey);
        if (!ctx.crypto().verify(timestamp, nonce, echostr, msgSignature)) {
            throw new IllegalArgumentException("企业微信回调签名校验失败");
        }
        return ctx.crypto().decrypt(echostr);
    }

    @Override
    public String handleMessageCallback(String channelKey, String msgSignature, String timestamp, String nonce,
            String body) {
        CallbackContext ctx = callbackContext(channelKey);
        Map<String, String> outer = parseXml(body);
        String encrypt = outer.getOrDefault("Encrypt", "");
        if (!ctx.crypto().verify(timestamp, nonce, encrypt, msgSignature)) {
            throw new IllegalArgumentException("企业微信回调签名校验失败");
        }
        Map<String, String> message = parseXml(ctx.crypto().decrypt(encrypt));
        String msgType = message.getOrDefault("MsgType", "");
        String externalUser = message.getOrDefault("FromUserName", "");
        if ("text".equalsIgnoreCase(msgType)) {
            String chatId = message.getOrDefault("ChatId", message.getOrDefault("ChatID", "")).trim();
            boolean group = !chatId.isBlank();
            String content = message.getOrDefault("Content", "");
            String text = content;
            if (group) {
                String botName = configText(ctx.channel(), "botName");
                String prefix = configText(ctx.channel(), "groupTriggerPrefix");
                if (!isGroupAddressed(content, botName, prefix)) {
                    return "success";
                }
                text = stripGroupTrigger(content, botName, prefix);
                if (text.isBlank()) {
                    return "success";
                }
            }
            String msgId = message.getOrDefault("MsgId", "");
            String dedupId = msgId;
            if (dedupId.isBlank() && group) {
                dedupId = Utils.sha256Hex("wecom:" + ctx.channel().channelKey + ":" + chatId + ":"
                        + externalUser + ":" + text);
            }
            if (!dedupId.isBlank() && inboundMapper.insertIgnore(ctx.channel().id, dedupId, Instant.now()) == 0) {
                return "success";
            }
            final String finalText = text;
            final String groupConversationId = group ? chatId : null;
            Thread.ofVirtual().name("wecom-inbound-" + ctx.channel().id)
                    .start(() -> {
                        try {
                            if (groupConversationId != null) {
                                handleGroupTextMessage(ctx, groupConversationId, externalUser, finalText);
                            } else {
                                handleTextMessage(ctx, externalUser, finalText);
                            }
                        } catch (RuntimeException e) {
                            log.warn("处理企业微信消息失败（channel={}）：{}", ctx.channel().channelKey, e.getMessage());
                        }
                    });
            return "success";
        }
        if ("event".equalsIgnoreCase(msgType)
                && "template_card_event".equalsIgnoreCase(message.getOrDefault("Event", ""))) {
            String taskId = message.getOrDefault("TaskId", "");
            String eventKey = message.getOrDefault("EventKey", "");
            Thread.ofVirtual().name("wecom-card-" + ctx.channel().id)
                    .start(() -> {
                        try {
                            handleCardEvent(ctx, externalUser, taskId, eventKey);
                        } catch (RuntimeException e) {
                            log.warn("处理企业微信卡片事件失败（channel={}）：{}", ctx.channel().channelKey, e.getMessage());
                        }
                    });
            return "success";
        }
        return "success";
    }

    static boolean isGroupAddressed(String content, String botName, String prefix) {
        String text = content == null ? "" : content.trim();
        if (prefix != null && !prefix.isBlank() && text.startsWith(prefix)) {
            return true;
        }
        if (botName != null && !botName.isBlank() && text.contains("@" + botName)) {
            return true;
        }
        return text.startsWith("@");
    }

    static String stripGroupTrigger(String content, String botName, String prefix) {
        String text = content == null ? "" : content.trim();
        if (prefix != null && !prefix.isBlank() && text.startsWith(prefix)) {
            text = text.substring(prefix.length()).trim();
        }
        if (botName != null && !botName.isBlank() && text.startsWith("@" + botName)) {
            text = text.substring(botName.length() + 1).trim();
        }
        return text.replaceFirst("^(@\\S+\\s*)+", "").trim();
    }

    // ---------- 单聊消息与确认 ----------

    private void handleTextMessage(CallbackContext ctx, String externalUser, String content) {
        String text = content == null ? "" : content.trim();
        if (text.isEmpty()) {
            return;
        }
        WeComChannelRow channel = ctx.channel();
        String pendingKey = channel.id + ":" + externalUser;

        ChannelConversationRow conversation = conversationMapper.find(channel.id, externalUser).orElse(null);
        if (isResetCommand(text)) {
            pendingClarifyOptions.remove(pendingKey);
            if (conversation != null) {
                conversation.sessionId = null;
                conversation.updatedAt = Instant.now();
                conversationMapper.update(conversation);
            }
            sendText(ctx, externalUser, "已开启新会话，请直接告诉我要做什么。");
            return;
        }
        if ("取消".equals(text)) {
            pendingClarifyOptions.remove(pendingKey);
            if (conversation != null && conversation.lastRunId != null && conversation.userId != null) {
                try {
                    chatApi.cancelRun(channel.workspaceId, conversation.userId, conversation.lastRunId);
                    sendText(ctx, externalUser, "已取消当前运行。");
                } catch (RuntimeException e) {
                    sendText(ctx, externalUser, "当前没有可取消的运行。");
                }
            } else {
                sendText(ctx, externalUser, "当前没有进行中的运行。");
            }
            return;
        }
        ApprovalCommand approvalCommand = ApprovalCommand.parse(text);
        if (approvalCommand != null) {
            handleApprovalCommand(ctx, externalUser, approvalCommand);
            return;
        }
        Boolean textDecision = textDecision(text);
        if (textDecision != null) {
            pendingClarifyOptions.remove(pendingKey);
            ChannelConfirmationRow pending = confirmationMapper.findLatestPending(channel.id, externalUser).orElse(null);
            if (pending == null) {
                sendText(ctx, externalUser, "当前没有待确认的操作。如需开启新会话请发送「新会话」。");
            } else {
                decideConfirmation(ctx, pending, textDecision, externalUser, false, null, null);
            }
            return;
        }

        PendingClarify pendingClarify = pendingClarifyOptions.get(pendingKey);
        if (pendingClarify != null) {
            pendingClarifyOptions.remove(pendingKey);
            text = mapClarifyReply(text, pendingClarify.options());
        }

        ExternalIdentityResolver.ResolvedUser user = resolveSender(ctx, externalUser);
        Instant now = Instant.now();
        if (conversation == null) {
            conversation = new ChannelConversationRow();
            conversation.workspaceId = channel.workspaceId;
            conversation.channelId = channel.id;
            conversation.externalUserId = externalUser;
            conversation.userId = user.userId();
            conversation.agentProfileId = channel.defaultAgentProfileId;
            conversation.createdAt = now;
            conversation.updatedAt = now;
            conversationMapper.insert(conversation);
        } else if (!Long.valueOf(user.userId()).equals(conversation.userId)) {
            conversation.userId = user.userId();
        }

        RunView run;
        try {
            run = startRunWithSession(channel, conversation, user, text);
        } catch (RuntimeException e) {
            log.warn("企业微信消息触发 Run 失败（channel={}）：{}", channel.channelKey, e.getMessage());
            recordAudit(channel, user, null, "channel.wecom.inbound", "企业微信消息触发 Run", 500, false, e.getMessage());
            sendText(ctx, externalUser, "处理消息时出错：" + safeMessage(e));
            return;
        }
        conversation.lastRunId = run.id();
        conversation.updatedAt = Instant.now();
        conversationMapper.update(conversation);
        recordAudit(channel, user, run.id(), "channel.wecom.inbound", "企业微信消息触发 Run", 200, true, null);
        long sessionId = conversation.sessionId;
        Thread.ofVirtual().name("wecom-run-" + run.id())
                .start(() -> watchRun(ctx, externalUser, null, user.userId(), sessionId, run.id()));
    }

    // ---------- 群聊消息 ----------

    private void handleGroupTextMessage(CallbackContext ctx, String conversationId, String externalUser,
            String content) {
        String text = content == null ? "" : content.trim();
        if (text.isEmpty()) {
            return;
        }
        WeComChannelRow channel = ctx.channel();
        int limit = settingsApi.getInt(channel.workspaceId, "channels.groupRateLimitPerMinute");
        if (!rateLimiter.tryAcquire(channel.id + ":" + conversationId, limit)) {
            sendText(ctx, externalUser, "群消息发送过于频繁，请稍后再试。");
            return;
        }
        ExternalIdentityResolver.ResolvedUser actor = resolveSender(ctx, externalUser);
        String pendingKey = channel.id + ":g:" + conversationId;
        ChannelGroupSessionRow group = groupSessionMapper.find("wecom", channel.channelKey, conversationId)
                .orElse(null);
        if (isResetCommand(text)) {
            pendingClarifyOptions.remove(pendingKey);
            if (group != null) {
                group.sessionId = null;
                group.updatedAt = Instant.now();
                groupSessionMapper.update(group);
            }
            sendText(ctx, externalUser, "已开启新会话，请直接告诉我要做什么。");
            return;
        }
        if ("取消".equals(text)) {
            pendingClarifyOptions.remove(pendingKey);
            if (group != null && group.lastRunId != null
                    && (externalUser.equals(group.lastTriggerExternalUserId) || isAdmin(actor))) {
                try {
                    chatApi.cancelRun(channel.workspaceId, group.ownerUserId, group.lastRunId);
                    sendText(ctx, externalUser, "已取消当前运行。");
                } catch (RuntimeException e) {
                    sendText(ctx, externalUser, "当前没有可取消的运行。");
                }
            } else {
                sendText(ctx, externalUser, "当前没有进行中的运行。");
            }
            return;
        }
        ApprovalCommand approvalCommand = ApprovalCommand.parse(text);
        if (approvalCommand != null) {
            handleApprovalCommand(ctx, externalUser, approvalCommand);
            return;
        }
        Boolean decision = textDecision(text);
        if (decision != null) {
            pendingClarifyOptions.remove(pendingKey);
            ChannelConfirmationRow pending = confirmationMapper
                    .findLatestPendingByConversation(channel.id, conversationId).orElse(null);
            if (pending == null) {
                sendText(ctx, externalUser, "当前没有待确认的操作。如需开启新会话请发送「新会话」。");
            } else {
                decideConfirmation(ctx, pending, decision, externalUser, true, actor.role(), actor.userId());
            }
            return;
        }
        PendingClarify pendingClarify = pendingClarifyOptions.get(pendingKey);
        if (pendingClarify != null) {
            if (!pendingClarify.ownerExternalUser().equals(externalUser) && !isAdmin(actor)) {
                sendText(ctx, externalUser, "仅原提问者可回答该澄清问题。");
                return;
            }
            pendingClarifyOptions.remove(pendingKey);
            text = mapClarifyReply(text, pendingClarify.options());
        }
        Instant now = Instant.now();
        long ownerId;
        if (group == null) {
            Long configuredOwner = configLong(channel, "groupOwnerUserId");
            ownerId = configuredOwner != null ? configuredOwner : actor.userId();
            ChannelGroupSessionRow created = new ChannelGroupSessionRow();
            created.workspaceId = channel.workspaceId;
            created.channelType = "wecom";
            created.channelKey = channel.channelKey;
            created.conversationId = conversationId;
            created.ownerUserId = ownerId;
            created.createdAt = now;
            created.updatedAt = now;
            try {
                created.sessionId = chatApi.createSession(channel.workspaceId, ownerId,
                        "企业微信群聊会话", channel.defaultAgentProfileId).id();
                groupSessionMapper.insert(created);
                group = created;
            } catch (DuplicateKeyException duplicate) {
                group = groupSessionMapper.find("wecom", channel.channelKey, conversationId)
                        .orElseThrow(() -> new IllegalStateException("群聊会话映射创建冲突"));
                ownerId = group.ownerUserId;
                if (group.sessionId == null) {
                    group.sessionId = chatApi.createSession(channel.workspaceId, ownerId,
                            "企业微信群聊会话", channel.defaultAgentProfileId).id();
                    group.updatedAt = Instant.now();
                    groupSessionMapper.update(group);
                }
            }
        } else {
            ownerId = group.ownerUserId;
            if (group.sessionId == null) {
                group.sessionId = chatApi.createSession(channel.workspaceId, ownerId,
                        "企业微信群聊会话", channel.defaultAgentProfileId).id();
                group.updatedAt = Instant.now();
                groupSessionMapper.update(group);
            }
        }
        long sessionId = group.sessionId;
        RunView run;
        try {
            run = startGroupRun(channel, group, ownerId, sessionId, text);
        } catch (RuntimeException e) {
            log.warn("企业微信群聊消息触发 Run 失败（channel={}）：{}", channel.channelKey, e.getMessage());
            recordAudit(channel, actor, null, "channel.wecom.group.inbound", "企业微信群里消息触发 Run",
                    500, false, e.getMessage());
            sendText(ctx, externalUser, "处理消息时出错：" + safeMessage(e));
            return;
        }
        group.lastRunId = run.id();
        group.lastTriggerExternalUserId = externalUser;
        group.updatedAt = Instant.now();
        groupSessionMapper.update(group);
        recordAudit(channel, actor, run.id(), "channel.wecom.group.inbound", "企业微信群聊消息触发 Run",
                200, true, null);
        long finalSessionId = group.sessionId;
        long finalOwnerId = ownerId;
        Thread.ofVirtual().name("wecom-group-run-" + run.id())
                .start(() -> watchRun(ctx, externalUser, conversationId, finalOwnerId, finalSessionId, run.id()));
    }

    private RunView startGroupRun(WeComChannelRow channel, ChannelGroupSessionRow group, long ownerId, long sessionId,
            String text) {
        try {
            return triggerDispatch.startRun(channel.workspaceId, ownerId, sessionId, text, "wecom");
        } catch (NotFoundException e) {
            long recreated = chatApi.createSession(channel.workspaceId, ownerId, "企业微信群聊会话",
                    channel.defaultAgentProfileId).id();
            group.sessionId = recreated;
            group.updatedAt = Instant.now();
            groupSessionMapper.update(group);
            return triggerDispatch.startRun(channel.workspaceId, ownerId, recreated, text, "wecom");
        }
    }

    private static boolean isAdmin(ExternalIdentityResolver.ResolvedUser actor) {
        return actor != null && "ADMIN".equalsIgnoreCase(actor.role());
    }

    private ExternalIdentityResolver.ResolvedUser resolveSender(CallbackContext ctx, String externalUser) {
        WeComChannelRow channel = ctx.channel();
        return identityResolver.resolve(channel.workspaceId, "wecom", ctx.creds().corpId(), externalUser, null,
                externalUser, externalUser, ctx.creds().autoProvision());
    }

    // ---------- 审批指令 ----------

    private void handleApprovalCommand(CallbackContext ctx, String externalUser, ApprovalCommand command) {
        WeComChannelRow channel = ctx.channel();
        if (!settingsApi.isFeatureEnabled(channel.workspaceId, "workflow")) {
            sendText(ctx, externalUser, "工作流模块未启用，无法处理审批指令。");
            return;
        }
        WorkflowApi workflow = workflowApi.getIfAvailable();
        if (workflow == null) {
            sendText(ctx, externalUser, "工作流模块未启用，无法处理审批指令。");
            return;
        }
        ExternalIdentityResolver.ResolvedUser actor;
        try {
            actor = resolveSender(ctx, externalUser);
        } catch (RuntimeException e) {
            sendText(ctx, externalUser, "无法识别你的成员身份，审批指令未执行。");
            return;
        }
        long runId = command.runId();
        try {
            WorkflowApi.WorkflowRunView run = workflow.getRun(channel.workspaceId, runId);
            if (!"WAITING_APPROVAL".equals(run.status()) || run.currentStepIndex() < 0) {
                sendText(ctx, externalUser, "运行 #" + runId + " 当前没有等待审批的步骤。");
                return;
            }
            int stepIndex = run.currentStepIndex();
            String stepName = run.steps().stream().filter(step -> step.index() == stepIndex)
                    .map(WorkflowApi.RunStepView::name).findFirst().orElse("步骤 " + (stepIndex + 1));
            if (command.action() == ApprovalCommand.Action.TRANSFER) {
                workflow.transferStep(channel.workspaceId, actor.userId(), runId, stepIndex, command.toUserId(),
                        command.comment());
                sendText(ctx, externalUser, "已将运行 #" + runId + " 的审批转交给用户 " + command.toUserId() + "。");
            } else if (command.action() == ApprovalCommand.Action.APPROVE) {
                WorkflowApi.WorkflowRunView updated = workflow.decideStep(channel.workspaceId, actor.userId(),
                        runId, stepIndex, true, command.comment());
                String suffix = "COMPLETED".equals(updated.status()) ? "，审批已通过。"
                        : "WAITING_APPROVAL".equals(updated.status()) ? "，等待其他审批人。" : "。";
                sendText(ctx, externalUser, "已同意运行 #" + runId + " 的步骤「" + stepName + "」" + suffix);
            } else {
                workflow.decideStep(channel.workspaceId, actor.userId(), runId, stepIndex, false, command.comment());
                sendText(ctx, externalUser, "已拒绝运行 #" + runId + " 的步骤「" + stepName + "」。");
            }
        } catch (AccessDeniedException e) {
            sendText(ctx, externalUser, "无权审批运行 #" + runId + "：" + safeMessage(e));
        } catch (NotFoundException e) {
            sendText(ctx, externalUser, "工作流运行不存在：" + runId);
        } catch (RuntimeException e) {
            sendText(ctx, externalUser, "审批指令执行失败：" + safeMessage(e));
        }
    }

    private RunView startRunWithSession(WeComChannelRow channel, ChannelConversationRow conversation,
            ExternalIdentityResolver.ResolvedUser user, String text) {
        Long sessionId = conversation.sessionId;
        if (sessionId == null) {
            sessionId = createConversationSession(channel, conversation, user);
        }
        try {
            return triggerDispatch.startRun(channel.workspaceId, user.userId(), sessionId, text, "wecom");
        } catch (NotFoundException e) {
            // 会话被删除时自动重建
            sessionId = createConversationSession(channel, conversation, user);
            return triggerDispatch.startRun(channel.workspaceId, user.userId(), sessionId, text, "wecom");
        }
    }

    private Long createConversationSession(WeComChannelRow channel, ChannelConversationRow conversation,
            ExternalIdentityResolver.ResolvedUser user) {
        Long sessionId = chatApi.createSession(channel.workspaceId, user.userId(), "企业微信会话",
                channel.defaultAgentProfileId).id();
        conversation.sessionId = sessionId;
        conversation.userId = user.userId();
        conversation.updatedAt = Instant.now();
        conversationMapper.update(conversation);
        return sessionId;
    }

    private void watchRun(CallbackContext ctx, String externalUser, String groupConversationId, long runUserId,
            long sessionId, long runId) {
        AtomicBoolean finalSent = new AtomicBoolean(false);
        AtomicReference<RunSubscription> subscription = new AtomicReference<>();
        // 本轮 ask_user_question 的工具调用（stepId 与 argumentsJson），tool.finished 时渲染为文本 + 编号
        AtomicReference<PendingClarifyCall> clarifyCall = new AtomicReference<>();
        try {
            RunSubscription sub = chatApi.subscribeRun(ctx.channel().workspaceId, runUserId, runId, 0,
                    event -> onRunEvent(ctx, externalUser, groupConversationId, runUserId, sessionId, runId, event,
                            finalSent, subscription, clarifyCall));
            subscription.set(sub);
        } catch (RuntimeException e) {
            log.debug("订阅企业微信 Run 事件失败（run={}）：{}", runId, e.getMessage());
        }
    }

    private void onRunEvent(CallbackContext ctx, String externalUser, String groupConversationId, long runUserId,
            long sessionId, long runId, RunStreamEvent event, AtomicBoolean finalSent,
            AtomicReference<RunSubscription> subscription, AtomicReference<PendingClarifyCall> clarifyCall) {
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
                            String key = groupConversationId != null && !groupConversationId.isBlank()
                                    ? ctx.channel().id + ":g:" + groupConversationId
                                    : ctx.channel().id + ":" + externalUser;
                            pendingClarifyOptions.put(key, new PendingClarify(List.copyOf(labels), externalUser));
                        }
                        sendText(ctx, externalUser, text);
                    }
                }
            }
            case "confirmation.required" -> {
                long stepId = asLong(data.get("stepId"));
                String toolName = String.valueOf(data.getOrDefault("toolName", "工具"));
                String argumentsPreview = maskAndTruncate(String.valueOf(data.getOrDefault("argumentsJson", "{}")));
                ChannelConfirmationRow row = new ChannelConfirmationRow();
                row.taskId = "cf_" + UUID.randomUUID().toString().replace("-", "");
                row.channelId = ctx.channel().id;
                row.workspaceId = ctx.channel().workspaceId;
                row.userId = runUserId;
                row.externalUserId = externalUser;
                row.conversationId = groupConversationId;
                row.sessionId = sessionId;
                row.runId = runId;
                row.stepId = stepId;
                row.toolName = toolName.length() > 255 ? toolName.substring(0, 255) : toolName;
                row.argumentsPreview = argumentsPreview;
                row.status = "PENDING";
                long timeoutSeconds = settingsApi.getInt(ctx.channel().workspaceId, "wecom.confirmTimeoutSeconds");
                row.expiresAt = Instant.now().plusSeconds(timeoutSeconds);
                row.createdAt = Instant.now();
                confirmationMapper.insert(row);
                Thread.ofVirtual().name("wecom-confirm-card-" + row.id).start(() -> sendConfirmationPrompt(
                        ctx, externalUser, row));
            }
            case "message.done" -> {
                Object text = data.get("text");
                if (text != null && !String.valueOf(text).isBlank()) {
                    String content = String.valueOf(text);
                    if (finalSent.compareAndSet(false, true)) {
                        Thread.ofVirtual().name("wecom-reply-" + runId).start(() -> sendText(ctx, externalUser, content));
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
                    Thread.ofVirtual().name("wecom-reply-" + runId).start(() -> sendText(ctx, externalUser, message));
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
                // 其余事件（tool.started 等）不推送企业微信
            }
        }
    }

    private record PendingClarifyCall(long stepId, String argumentsJson) {}

    private record PendingClarify(List<String> options, String ownerExternalUser) {}

    /** 把 ask_user_question 入参渲染为企业微信文本 + 编号（选项按出现顺序扁平编号 1..N）；参数不可用返回空串。 */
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

    /** 把「1」「1,2」「1、2」这类编号回复映射为选项文字；无法映射时原样返回。 */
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

    private static String nodeText(JsonNode node) {
        return node != null && node.isTextual() ? node.asText().trim() : "";
    }

    private void handleCardEvent(CallbackContext ctx, String externalUser, String taskId, String eventKey) {
        ChannelConfirmationRow pending = taskId == null || taskId.isBlank()
                ? null : confirmationMapper.findByTaskId(taskId.trim()).orElse(null);
        if (pending == null) {
            sendText(ctx, externalUser, "该确认单不存在或已过期。");
            return;
        }
        boolean group = pending.conversationId != null && !pending.conversationId.isBlank();
        String role = null;
        Long actorUserId = null;
        if (group && !pending.externalUserId.equals(externalUser)) {
            try {
                ExternalIdentityResolver.ResolvedUser actor = resolveSender(ctx, externalUser);
                role = actor.role();
                actorUserId = actor.userId();
            } catch (RuntimeException ignored) {
                // 无法解析点击者身份时按非管理员处理
            }
        }
        decideConfirmation(ctx, pending, cardEventApprove(eventKey), externalUser, group, role, actorUserId);
    }

    private void decideConfirmation(CallbackContext ctx, ChannelConfirmationRow row, boolean approve,
            String externalUser, boolean group, String actorRole, Long actorUserId) {
        if (!row.externalUserId.equals(externalUser)) {
            if (!(group && "ADMIN".equalsIgnoreCase(actorRole))) {
                sendText(ctx, externalUser, "无权操作该确认：只有发起该任务的成员可以确认。");
                return;
            }
        }
        Instant now = Instant.now();
        boolean expired = row.expiresAt != null && row.expiresAt.isBefore(now);
        boolean finalApprove = approve && !expired;
        String status = expired ? "EXPIRED" : (approve ? "APPROVED" : "REJECTED");
        if (confirmationMapper.decide(row.id, status, now) == 0) {
            sendText(ctx, externalUser, "该确认已处理或已过期，无需重复操作。");
            return;
        }
        try {
            chatApi.confirmRun(row.workspaceId, row.userId, row.runId, row.stepId, finalApprove);
        } catch (RuntimeException e) {
            log.warn("企业微信确认回写失败（run={} step={}）：{}", row.runId, row.stepId, e.getMessage());
        }
        ExternalIdentityResolver.ResolvedUser user;
        try {
            user = resolveSender(ctx, externalUser);
        } catch (RuntimeException e) {
            user = new ExternalIdentityResolver.ResolvedUser(actorUserId != null ? actorUserId : row.userId,
                    externalUser, externalUser, actorRole == null ? "MEMBER" : actorRole, row.workspaceId);
        }
        recordAudit(ctx.channel(), user, row.runId, "channel.wecom.confirm", "企业微信确认工具执行", 200, true, null);
        String reply = expired
                ? "该确认已超时，已按拒绝处理。"
                : finalApprove
                        ? "已同意执行「" + row.toolName + "」，执行完成后会把结果发给你。"
                        : "已拒绝「" + row.toolName + "」，不会执行该操作。";
        sendText(ctx, externalUser, reply);
    }

    /** 过期确认由后台扫描器自动按拒绝处理并通知用户。 */
    public void expirePending(Instant now) {
        for (ChannelConfirmationRow row : confirmationMapper.listExpired(now)) {
            if (confirmationMapper.decide(row.id, "EXPIRED", now) == 0) {
                continue;
            }
            try {
                chatApi.confirmRun(row.workspaceId, row.userId, row.runId, row.stepId, false);
            } catch (RuntimeException e) {
                log.debug("过期确认回写失败（run={}）：{}", row.runId, e.getMessage());
            }
            try {
                WeComChannelRow channel = channelMapper.find(row.channelId, row.workspaceId).orElse(null);
                if (channel != null && channel.enabled != null && channel.enabled) {
                    CallbackContext ctx = callbackContext(channel.channelKey);
                    sendText(ctx, row.externalUserId, "「" + row.toolName + "」确认已超时，已按拒绝处理。");
                }
            } catch (RuntimeException e) {
                log.debug("发送确认超时通知失败（run={}）：{}", row.runId, e.getMessage());
            }
        }
    }

    private void sendConfirmationPrompt(CallbackContext ctx, String externalUser, ChannelConfirmationRow row) {
        try {
            client.sendCard(ctx.creds(), externalUser, row.taskId,
                    ChannelCard.confirmation(row.taskId, row.toolName,
                            row.argumentsPreview == null ? "" : row.argumentsPreview));
        } catch (RuntimeException e) {
            log.warn("发送企业微信确认卡片失败，降级为文本确认（run={}）：{}", row.runId, e.getMessage());
            try {
                client.sendText(ctx.creds(), externalUser,
                        "需要确认执行工具「" + row.toolName + "」，请回复「同意」或「拒绝」（确认单号 " + row.taskId + "）。");
            } catch (RuntimeException sendError) {
                log.warn("发送企业微信文本确认失败（run={}）：{}", row.runId, sendError.getMessage());
            }
        }
    }

    private void sendText(CallbackContext ctx, String externalUser, String text) {
        try {
            client.sendText(ctx.creds(), externalUser, text);
        } catch (RuntimeException e) {
            log.warn("发送企业微信消息失败（user={}）：{}", externalUser, e.getMessage());
        }
    }

    @Override
    public void pushText(long workspaceId, String channelKey, String externalUserId, String content) {
        String user = requireText(externalUserId, "externalUserId", 128);
        String text = requireText(content, "content", 2000);
        WeComChannelRow row = channelKey == null ? null : channelMapper.findByKey(channelKey).orElse(null);
        if (row == null || row.enabled == null || !row.enabled || row.workspaceId == null
                || row.workspaceId != workspaceId) {
            throw new NotFoundException("企业微信渠道不存在或已停用");
        }
        if (!settingsApi.isFeatureEnabled(workspaceId, "wecom-channel")) {
            throw new NotFoundException("企业微信渠道模块未启用");
        }
        WeComCredentialProvider.Credentials creds = credentialProvider.wecomCredentials(row.providerId, workspaceId);
        client.sendText(creds, user, text);
    }

    // ---------- helpers ----------

    private record CallbackContext(WeComChannelRow channel, WeComCredentialProvider.Credentials creds,
            WeComCrypto crypto) {}

    private CallbackContext callbackContext(String channelKey) {
        WeComChannelRow row = channelKey == null ? null : channelMapper.findByKey(channelKey).orElse(null);
        if (row == null || row.enabled == null || !row.enabled) {
            throw new NotFoundException("企业微信渠道不存在或已停用");
        }
        if (!settingsApi.isFeatureEnabled(row.workspaceId, "wecom-channel")) {
            throw new NotFoundException("企业微信渠道模块未启用");
        }
        WeComCredentialProvider.Credentials creds = credentialProvider.wecomCredentials(row.providerId,
                row.workspaceId);
        WeComCrypto crypto = new WeComCrypto(secretCipher.decrypt(row.callbackTokenEnc),
                secretCipher.decrypt(row.encodingAesKeyEnc), creds.corpId());
        return new CallbackContext(row, creds, crypto);
    }

    private static void validateAesKey(String token, String encodingAesKey, String corpId) {
        try {
            new WeComCrypto(token, encodingAesKey, corpId);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("encodingAesKey 不合法：" + e.getMessage());
        }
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

    private static boolean cardEventApprove(String eventKey) {
        String key = eventKey == null ? "" : eventKey.trim().toLowerCase(Locale.ROOT);
        // 仅明确的同意按键才算同意（卡片按钮带 key=approve/reject）；未知/空 EventKey 一律按拒绝处理
        return key.equals("approve") || key.equals("同意") || key.equals("同意执行") || key.contains("approve");
    }

    private static String maskAndTruncate(String json) {
        String masked = SECRET_JSON.matcher(json == null ? "{}" : json).replaceAll("$1******$2");
        masked = masked.replaceAll("[\\r\\n]+", " ");
        return masked.length() <= 500 ? masked : masked.substring(0, 500) + "…";
    }

    private static long asLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private static String safeMessage(RuntimeException e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }

    private static Map<String, String> parseXml(String xml) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            Document document = factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
            Map<String, String> out = new LinkedHashMap<>();
            NodeList children = document.getDocumentElement().getChildNodes();
            for (int i = 0; i < children.getLength(); i++) {
                if (children.item(i).getNodeType() == org.w3c.dom.Node.ELEMENT_NODE) {
                    out.put(children.item(i).getNodeName(), children.item(i).getTextContent());
                }
            }
            return out;
        } catch (Exception e) {
            throw new IllegalArgumentException("企业微信回调 XML 解析失败");
        }
    }

    private static String requireText(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(field + " 长度不能超过 " + maxLength);
        }
        return trimmed;
    }

    private static JsonNode readObject(String json) {
        try {
            JsonNode node = Utils.jsonMapper().readTree(json == null || json.isBlank() ? "{}" : json);
            return node != null && node.isObject() ? node : Utils.jsonMapper().createObjectNode();
        } catch (Exception e) {
            return Utils.jsonMapper().createObjectNode();
        }
    }

    private static Map<String, Object> readObjectMap(String json) {
        Map<String, Object> out = new LinkedHashMap<>();
        readObject(json).properties().forEach(entry -> out.put(entry.getKey(), entry.getValue().asText("")));
        return out;
    }

    private static String configText(WeComChannelRow row, String key) {
        return readObject(row.configJson).path(key).asText("");
    }

    private static Long configLong(WeComChannelRow row, String key) {
        String text = configText(row, key).trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            long value = Long.parseLong(text);
            return value > 0 ? value : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private ChannelView toView(WeComChannelRow row) {
        return new ChannelView(row.id, row.channelKey, row.name, row.providerId, row.defaultAgentProfileId,
                row.enabled == null || row.enabled,
                row.callbackTokenEnc != null && !row.callbackTokenEnc.isBlank(),
                row.encodingAesKeyEnc != null && !row.encodingAesKeyEnc.isBlank(),
                row.createdAt, row.updatedAt,
                configText(row, "botName"), configText(row, "groupTriggerPrefix"),
                configLong(row, "groupOwnerUserId"));
    }

    private static Map<String, Object> snapshot(WeComChannelRow row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("channelKey", row.channelKey);
        out.put("name", row.name);
        out.put("providerId", row.providerId);
        out.put("defaultAgentProfileId", row.defaultAgentProfileId);
        out.put("enabled", row.enabled);
        return out;
    }

    private void recordAudit(WeComChannelRow channel, ExternalIdentityResolver.ResolvedUser user, Long runId,
            String action, String description, int statusCode, boolean success, String errorMessage) {
        try {
            auditLogApi.record(new AuditLogApi.AuditLogEntry(
                    channel.workspaceId, user.userId(), user.username(), user.displayName(), user.role(),
                    action, description, "POST", "/api/v1/channels/wecom/{channelKey}/callback",
                    runId == null ? "channel" : "run", runId == null ? channel.channelKey : String.valueOf(runId),
                    statusCode, success, errorMessage, null, null, null, null));
        } catch (RuntimeException e) {
            log.debug("记录企业微信渠道审计失败：{}", e.getMessage());
        }
    }
}
