package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.admin.PushDeliveryApi;
import io.github.xiaou61.plugento.kernel.api.channel.ImChannelApi;
import io.github.xiaou61.plugento.kernel.api.channel.WeComChannelApi;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.persistence.PushDeliveryMapper;
import io.github.xiaou61.plugento.kernel.persistence.PushDeliveryRow;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 主动推送投递（ADR-0081/0084）：把文本推送到企业微信/钉钉/飞书/邮件并记录到 push_deliveries；
 * 失败按 plugento.push.max-attempts / retry-delay-ms 重试，成功或耗尽后落 SUCCESS/FAILED 与最后错误。
 */
@Service
public class PushDeliveryService implements PushDeliveryApi {

    private static final List<String> CHANNEL_TYPES = List.of("wecom", "dingtalk", "feishu", "email");
    private static final List<String> STATUSES = List.of("PENDING", "SUCCESS", "FAILED");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final PushDeliveryMapper mapper;
    private final ObjectProvider<WeComChannelApi> weComApi;
    private final ObjectProvider<ImChannelApi> imChannelApi;
    private final EmailSender emailSender;
    private final int maxAttempts;
    private final long retryDelayMs;

    public PushDeliveryService(PushDeliveryMapper mapper, ObjectProvider<WeComChannelApi> weComApi,
            ObjectProvider<ImChannelApi> imChannelApi, EmailSender emailSender,
            @Value("${plugento.push.max-attempts:3}") int maxAttempts,
            @Value("${plugento.push.retry-delay-ms:2000}") long retryDelayMs) {
        this.mapper = mapper;
        this.weComApi = weComApi;
        this.imChannelApi = imChannelApi;
        this.emailSender = emailSender;
        this.maxAttempts = Math.max(1, maxAttempts);
        this.retryDelayMs = Math.max(0, retryDelayMs);
    }

    @Override
    public PageResult<PushDeliveryView> list(long workspaceId, String status, String sourceType, Long sourceId,
            PageQuery query) {
        String filter = status == null || status.isBlank() ? null : status.trim().toUpperCase(Locale.ROOT);
        if (filter != null && !STATUSES.contains(filter)) {
            throw new IllegalArgumentException("status 只支持 PENDING、SUCCESS 或 FAILED");
        }
        String source = Utils.trimToNull(sourceType);
        if (source != null && source.length() > 32) {
            throw new IllegalArgumentException("sourceType 长度不能超过 32");
        }
        PageQuery pageQuery = query == null ? new PageQuery(1, 10) : query;
        List<PushDeliveryView> items = mapper
                .list(workspaceId, filter, source, sourceId, pageQuery.size(), pageQuery.offset())
                .stream().map(PushDeliveryService::toView).toList();
        return PageResult.of(items, mapper.count(workspaceId, filter, source, sourceId), pageQuery);
    }

    @Override
    public PushDeliveryView retry(long workspaceId, long id) {
        PushDeliveryRow row = mapper.find(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("推送投递记录不存在：" + id));
        return deliver(workspaceId, row.sourceType, row.sourceId, row.channelType, row.channelKey, row.target,
                row.content);
    }

    /** 投递一条文本到指定渠道（最多 maxAttempts 次、间隔 retryDelayMs）；始终落一条投递记录并返回最终视图。 */
    @Override
    public PushDeliveryView deliver(long workspaceId, String sourceType, Long sourceId, String channelType,
            String channelKey, String target, String content) {
        String type = normalizeType(channelType);
        String cleanTarget = target == null ? "" : target.trim();
        if ("email".equals(type) && !EMAIL.matcher(cleanTarget).matches()) {
            throw new IllegalArgumentException("邮箱地址不合法：" + cleanTarget);
        }
        Instant now = Instant.now();
        PushDeliveryRow row = new PushDeliveryRow();
        row.workspaceId = workspaceId;
        row.sourceType = sourceType == null || sourceType.isBlank() ? "manual" : Utils.truncate(sourceType.trim(), 32);
        row.sourceId = sourceId;
        row.channelType = type;
        row.channelKey = channelKey == null ? "" : channelKey.trim();
        row.target = cleanTarget;
        row.content = content == null ? "" : content;
        row.status = "PENDING";
        row.attempts = 0;
        row.createdAt = now;
        row.updatedAt = now;
        mapper.insert(row);
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                send(type, workspaceId, row.channelKey, row.target, row.content);
                row.status = "SUCCESS";
                row.attempts = attempt;
                row.lastError = null;
                row.updatedAt = Instant.now();
                mapper.update(row);
                return toView(row);
            } catch (RuntimeException e) {
                row.attempts = attempt;
                row.lastError = Utils.truncate(
                        e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName()
                                : e.getMessage(), 500);
                row.updatedAt = Instant.now();
                if (attempt < maxAttempts && retryDelayMs > 0) {
                    try {
                        Thread.sleep(retryDelayMs);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        row.status = "FAILED";
        row.updatedAt = Instant.now();
        mapper.update(row);
        return toView(row);
    }

    private void send(String channelType, long workspaceId, String channelKey, String target, String content) {
        if ("email".equals(channelType)) {
            emailSender.send(target, "Plugento 主动推送", content);
            return;
        }
        if ("wecom".equals(channelType)) {
            WeComChannelApi api = weComApi.getIfAvailable();
            if (api == null) {
                throw new IllegalStateException("企业微信渠道模块未启用");
            }
            api.pushText(workspaceId, channelKey, target, content);
            return;
        }
        ImChannelApi api = imChannelApi.getIfAvailable();
        if (api == null) {
            throw new IllegalStateException("IM 渠道模块未启用");
        }
        api.pushText(workspaceId, channelKey, target, content);
    }

    private static String normalizeType(String channelType) {
        String value = channelType == null ? "" : channelType.trim().toLowerCase(Locale.ROOT);
        if (!CHANNEL_TYPES.contains(value)) {
            throw new IllegalArgumentException("pushChannelType 只支持 wecom、dingtalk、feishu 或 email");
        }
        return value;
    }

    private static PushDeliveryView toView(PushDeliveryRow row) {
        return new PushDeliveryView(row.id == null ? 0 : row.id, row.workspaceId == null ? 0 : row.workspaceId,
                row.sourceType, row.sourceId, row.channelType, row.channelKey, row.target, row.content, row.status,
                row.attempts == null ? 0 : row.attempts, row.lastError, row.createdAt, row.updatedAt);
    }
}
