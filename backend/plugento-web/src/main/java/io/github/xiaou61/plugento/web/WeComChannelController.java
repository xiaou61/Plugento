package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.channel.WeComChannelApi;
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
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 企业微信双向渠道：公开回调（验签/解密/消息事件）与管理端渠道配置。 */
@RestController
@RequestMapping("/api/v1")
public class WeComChannelController {

    private static final int MAX_CALLBACK_BYTES = 1024 * 1024;

    private final ObjectProvider<WeComChannelApi> channelApi;
    private final PlatformSettingsApi settingsApi;

    public WeComChannelController(ObjectProvider<WeComChannelApi> channelApi, PlatformSettingsApi settingsApi) {
        this.channelApi = channelApi;
        this.settingsApi = settingsApi;
    }

    @GetMapping(value = "/channels/wecom/{channelKey}/callback", produces = MediaType.TEXT_PLAIN_VALUE)
    public String verify(@PathVariable String channelKey,
            @RequestParam(name = "msg_signature", required = false) String msgSignature,
            @RequestParam(required = false) String timestamp,
            @RequestParam(required = false) String nonce,
            @RequestParam(required = false) String echostr) {
        return api().verifyCallback(channelKey, msgSignature, timestamp, nonce, echostr);
    }

    @PostMapping(value = "/channels/wecom/{channelKey}/callback", produces = MediaType.TEXT_PLAIN_VALUE)
    public String inbound(@PathVariable String channelKey,
            @RequestParam(name = "msg_signature", required = false) String msgSignature,
            @RequestParam(required = false) String timestamp,
            @RequestParam(required = false) String nonce,
            HttpServletRequest request) {
        byte[] raw;
        try {
            raw = request.getInputStream().readNBytes(MAX_CALLBACK_BYTES + 1);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "读取回调报文失败");
        }
        if (raw.length > MAX_CALLBACK_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "回调报文过大");
        }
        return api().handleMessageCallback(channelKey, msgSignature, timestamp, nonce,
                new String(raw, StandardCharsets.UTF_8));
    }

    @GetMapping("/admin/wecom-channels")
    public List<WeComChannelApi.ChannelView> list(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        requireEnabled(user.workspaceId());
        return api().list(user.workspaceId());
    }

    @AuditAction(action = "wecom-channel.create", description = "新增企业微信渠道", targetType = "wecom-channel")
    @PostMapping("/admin/wecom-channels")
    public WeComChannelApi.ChannelView create(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody WeComChannelApi.ChannelInput input) {
        requireEnabled(user.workspaceId());
        return api().create(user.workspaceId(), user.userId(), input);
    }

    @AuditAction(action = "wecom-channel.update", description = "修改企业微信渠道", targetType = "wecom-channel")
    @PatchMapping("/admin/wecom-channels/{id}")
    public WeComChannelApi.ChannelView update(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody WeComChannelApi.ChannelInput input) {
        requireEnabled(user.workspaceId());
        return api().update(user.workspaceId(), id, input);
    }

    @AuditAction(action = "wecom-channel.delete", description = "删除企业微信渠道", targetType = "wecom-channel")
    @DeleteMapping("/admin/wecom-channels/{id}")
    public ResponseEntity<Void> delete(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        requireEnabled(user.workspaceId());
        api().delete(user.workspaceId(), id);
        return ResponseEntity.noContent().build();
    }

    private void requireEnabled(long workspaceId) {
        if (!settingsApi.isFeatureEnabled(workspaceId, "wecom-channel")) {
            throw new NotFoundException("企业微信渠道模块未启用");
        }
    }

    private WeComChannelApi api() {
        WeComChannelApi api = channelApi.getIfAvailable();
        if (api == null) {
            throw new NotFoundException("企业微信渠道模块未启用");
        }
        return api;
    }
}
