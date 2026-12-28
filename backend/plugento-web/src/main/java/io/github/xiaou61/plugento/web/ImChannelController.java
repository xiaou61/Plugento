package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.channel.ImChannelApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** 钉钉 / 飞书机器人双向渠道：公开回调与管理端渠道配置。 */
@RestController
@RequestMapping("/api/v1")
public class ImChannelController {

    private static final int MAX_CALLBACK_BYTES = 1024 * 1024;

    private final ObjectProvider<ImChannelApi> channelApi;
    private final PlatformSettingsApi settingsApi;

    public ImChannelController(ObjectProvider<ImChannelApi> channelApi, PlatformSettingsApi settingsApi) {
        this.channelApi = channelApi;
        this.settingsApi = settingsApi;
    }

    @PostMapping(value = "/channels/dingtalk/{channelKey}/callback", produces = MediaType.APPLICATION_JSON_VALUE)
    public String dingTalkInbound(@PathVariable String channelKey,
            @RequestHeader(name = "timestamp", required = false) String timestamp,
            @RequestHeader(name = "sign", required = false) String sign,
            HttpServletRequest request) {
        return api().handleDingTalkCallback(channelKey, timestamp, sign, readBody(request));
    }

    @PostMapping(value = "/channels/feishu/{channelKey}/callback", produces = MediaType.APPLICATION_JSON_VALUE)
    public String feishuInbound(@PathVariable String channelKey,
            @RequestHeader(name = "X-Lark-Request-Timestamp", required = false) String timestamp,
            @RequestHeader(name = "X-Lark-Request-Nonce", required = false) String nonce,
            @RequestHeader(name = "X-Lark-Signature", required = false) String signature,
            HttpServletRequest request) {
        return api().handleFeishuCallback(channelKey, timestamp, nonce, signature, readBody(request));
    }

    @GetMapping("/admin/im-channels")
    public List<ImChannelApi.ChannelView> list(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        requireEnabled(user.workspaceId());
        return api().list(user.workspaceId());
    }

    @AuditAction(action = "im-channel.create", description = "新增钉钉/飞书渠道", targetType = "im-channel")
    @PostMapping("/admin/im-channels")
    public ImChannelApi.ChannelView create(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody ImChannelApi.ChannelInput input) {
        requireEnabled(user.workspaceId());
        return api().create(user.workspaceId(), user.userId(), input);
    }

    @AuditAction(action = "im-channel.update", description = "修改钉钉/飞书渠道", targetType = "im-channel")
    @PatchMapping("/admin/im-channels/{id}")
    public ImChannelApi.ChannelView update(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody ImChannelApi.ChannelInput input) {
        requireEnabled(user.workspaceId());
        return api().update(user.workspaceId(), id, input);
    }

    @AuditAction(action = "im-channel.delete", description = "删除钉钉/飞书渠道", targetType = "im-channel")
    @DeleteMapping("/admin/im-channels/{id}")
    public ResponseEntity<Void> delete(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        requireEnabled(user.workspaceId());
        api().delete(user.workspaceId(), id);
        return ResponseEntity.noContent().build();
    }

    private String readBody(HttpServletRequest request) {
        byte[] raw;
        try {
            raw = request.getInputStream().readNBytes(MAX_CALLBACK_BYTES + 1);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "读取回调报文失败");
        }
        if (raw.length > MAX_CALLBACK_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "回调报文过大");
        }
        return new String(raw, StandardCharsets.UTF_8);
    }

    private void requireEnabled(long workspaceId) {
        if (!settingsApi.isFeatureEnabled(workspaceId, "im-channel")) {
            throw new NotFoundException("IM 渠道模块未启用");
        }
    }

    private ImChannelApi api() {
        ImChannelApi api = channelApi.getIfAvailable();
        if (api == null) {
            throw new NotFoundException("IM 渠道模块未启用");
        }
        return api;
    }
}
