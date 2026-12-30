package io.github.xiaou61.plugento.channel.wecom;

import io.github.xiaou61.plugento.channel.wecom.persistence.ChannelConfirmationMapper;
import io.github.xiaou61.plugento.channel.wecom.persistence.ChannelConfirmationRow;
import io.github.xiaou61.plugento.channel.wecom.persistence.ChannelConversationMapper;
import io.github.xiaou61.plugento.channel.wecom.persistence.ChannelConversationRow;
import io.github.xiaou61.plugento.channel.wecom.persistence.ChannelInboundMapper;
import io.github.xiaou61.plugento.channel.wecom.persistence.WeComChannelMapper;
import io.github.xiaou61.plugento.channel.wecom.persistence.WeComChannelRow;
import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.admin.AuditLogApi;
import io.github.xiaou61.plugento.kernel.api.channel.WeComChannelApi;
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
import java.io.StringReader;
import java.security.SecureRandom;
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
import javax.xml.parsers.DocumentBuilderFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import tools.jackson.databind.JsonNode;

/** 企业微信双向渠道：自建应用回调（验签/解密/去重）、消息触发 Run、互动卡片确认与结果回发。 */
@Service
public class WeComChannelService implements WeComChannelApi {

    private static final Logger log = LoggerFactory.getLogger(WeComChannelService.class);
    private static final Pattern CHANNEL_KEY = Pattern.compile("^[a-z0-9][a-z0-9-]{1,63}$");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern SECRET_JSON = Pattern.compile(
            "(?i)(\"(?:apiKey|api_key|token|password|secret|authorization|accessToken)\"\\s*:\\s*\")[^\"]*(\")");
    private static final String TOOL_ASK_USER_QUESTION = "ask_user_question";

    private final WeComChannelMapper channelMapper;
    private final ChannelConversationMapper conversationMapper;
    private final ChannelInboundMapper inboundMapper;
    private final ChannelConfirmationMapper confirmationMapper;
    private final WeComCredentialProvider credentialProvider;
    private final ExternalIdentityResolver identityResolver;
    private final ChatApi chatApi;
    private final AuditLogApi auditLogApi;
    private final SecretCipher secretCipher;
    private final PlatformSettingsApi settingsApi;
    private final TriggerDispatchApi triggerDispatch;
    private final WeComClient client = new WeComClient();
    /** 待编号回选的澄清选项（key=渠道id:外部用户）；单实例内存态，用户下一条文本即消费清除。 */
    private final Map<String, List<String>> pendingClarifyOptions = new ConcurrentHashMap<>();

    public WeComChannelService(WeComChannelMapper channelMapper, ChannelConversationMapper conversationMapper,
            ChannelInboundMapper inboundMapper, ChannelConfirmationMapper confirmationMapper,
            WeComCredentialProvider credentialProvider, ExternalIdentityResolver identityResolver,
            ChatApi chatApi, AuditLogApi auditLogApi, SecretCipher secretCipher,
            PlatformSettingsApi settingsApi, TriggerDispatchApi triggerDispatch) {
        this.channelMapper = channelMapper;
        this.conversationMapper = conversationMapper;
        this.inboundMapper = inboundMapper;
        this.confirmationMapper = confirmationMapper;
        this.credentialProvider = credentialProvider;
        this.identityResolver = identityResolver;
        this.chatApi = chatApi;
        this.auditLogApi = auditLogApi;
        this.secretCipher = secretCipher;
        this.settingsApi = settingsApi;
        this.triggerDispatch = triggerDispatch;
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
            String msgId = message.getOrDefault("MsgId", "");
            if (!msgId.isBlank() && inboundMapper.insertIgnore(ctx.channel().id, msgId, Instant.now()) == 0) {
                return "success";
            }
            String content = message.getOrDefault("Content", "");
            Thread.ofVirtual().name("wecom-inbound-" + ctx.channel().id)
                    .start(() -> {
                        try {
                            handleTextMessage(ctx, externalUser, content);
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

    // ---------- 入站消息与确认 ----------

    private void handleTextMessage(CallbackContext ctx, String externalUser, String content) {
        String text = content == null ? "" : content.trim();
        if (text.isEmpty()) {
            return;
        }
        WeComChannelRow channel = ctx.channel();
        WeComCredentialProvider.Credentials creds = ctx.creds();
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
        Boolean textDecision = textDecision(text);
        if (textDecision != null) {
            pendingClarifyOptions.remove(pendingKey);
            ChannelConfirmationRow pending = confirmationMapper.findLatestPending(channel.id, externalUser).orElse(null);
            if (pending == null) {
                sendText(ctx, externalUser, "当前没有待确认的操作。如需开启新会话请发送「新会话」。");
            } else {
                decideConfirmation(ctx, pending, textDecision, externalUser);
            }
            return;
        }

        List<String> clarifyOptions = pendingClarifyOptions.remove(pendingKey);
        if (clarifyOptions != null) {
            text = mapClarifyReply(text, clarifyOptions);
        }

        ExternalIdentityResolver.ResolvedUser user = identityResolver.resolve(channel.workspaceId, "wecom",
                creds.corpId(), externalUser, null, externalUser, externalUser, creds.autoProvision());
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
                .start(() -> watchRun(ctx, externalUser, user, sessionId, run.id()));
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

    private void watchRun(CallbackContext ctx, String externalUser, ExternalIdentityResolver.ResolvedUser user,
            long sessionId, long runId) {
        AtomicBoolean finalSent = new AtomicBoolean(false);
        AtomicReference<RunSubscription> subscription = new AtomicReference<>();
        // 本轮 ask_user_question 的工具调用（stepId 与 argumentsJson），tool.finished 时渲染为文本 + 编号
        AtomicReference<PendingClarifyCall> clarifyCall = new AtomicReference<>();
        try {
            RunSubscription sub = chatApi.subscribeRun(ctx.channel().workspaceId, user.userId(), runId, 0,
                    event -> onRunEvent(ctx, externalUser, user, sessionId, runId, event, finalSent, subscription,
                            clarifyCall));
            subscription.set(sub);
        } catch (RuntimeException e) {
            log.debug("订阅企业微信 Run 事件失败（run={}）：{}", runId, e.getMessage());
        }
    }

    private void onRunEvent(CallbackContext ctx, String externalUser, ExternalIdentityResolver.ResolvedUser user,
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
                            pendingClarifyOptions.put(ctx.channel().id + ":" + externalUser, List.copyOf(labels));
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
                row.userId = user.userId();
                row.externalUserId = externalUser;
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
        decideConfirmation(ctx, pending, cardEventApprove(eventKey), externalUser);
    }

    private void decideConfirmation(CallbackContext ctx, ChannelConfirmationRow row, boolean approve,
            String externalUser) {
        if (!row.externalUserId.equals(externalUser)) {
            sendText(ctx, externalUser, "无权操作该确认：只有发起该任务的成员可以确认。");
            return;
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
        ExternalIdentityResolver.ResolvedUser user = identityResolver.resolve(row.workspaceId, "wecom",
                ctx.creds().corpId(), externalUser, null, externalUser, externalUser, false);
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
            client.sendConfirmCard(ctx.creds(), externalUser, row.taskId, row.toolName,
                    row.argumentsPreview == null ? "" : row.argumentsPreview);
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

    private ChannelView toView(WeComChannelRow row) {
        return new ChannelView(row.id, row.channelKey, row.name, row.providerId, row.defaultAgentProfileId,
                row.enabled == null || row.enabled,
                row.callbackTokenEnc != null && !row.callbackTokenEnc.isBlank(),
                row.encodingAesKeyEnc != null && !row.encodingAesKeyEnc.isBlank(),
                row.createdAt, row.updatedAt);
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

    private static String randomToken(int bytes) {
        byte[] raw = new byte[bytes];
        RANDOM.nextBytes(raw);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }
}
