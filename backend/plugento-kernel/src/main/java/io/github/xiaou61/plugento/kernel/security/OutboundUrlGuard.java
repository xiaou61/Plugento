package io.github.xiaou61.plugento.kernel.security;

import io.github.xiaou61.plugento.kernel.api.security.OutboundUrlPolicy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 出站 Webhook URL 校验（ADR-0070）：委托 {@link OutboundUrlPolicy}（kernel-api 公共策略，MCP Registry 发现等出站入口复用）。
 * 仅 http/https、禁止内嵌用户名口令；默认拒绝回环/私网/链路本地/CGNAT/IPv6 ULA/多播等非公网地址
 * （PLUGENTO_OUTBOUND_WEBHOOK_ALLOW_PRIVATE=true 可放行）。校验发生在保存与每次投递前
 * （DNS 重绑定防护依赖校验与连接间时间窗，见 ADR 已知限制）。
 */
@Component
public class OutboundUrlGuard {

    private final boolean allowPrivate;

    public OutboundUrlGuard(@Value("${plugento.outbound-webhook.allow-private:false}") boolean allowPrivate) {
        this.allowPrivate = allowPrivate;
    }

    /** 校验并返回去除首尾空白后的 URL；不合法抛出 IllegalArgumentException（400）。 */
    public String validate(String url) {
        return validate(url, allowPrivate);
    }

    public static String validate(String url, boolean allowPrivate) {
        return OutboundUrlPolicy.validate(url, allowPrivate, "Webhook URL");
    }

    /** 通用出站 URL 校验（label 用于错误消息，如「MCP Registry 地址」）。 */
    public static String validate(String url, boolean allowPrivate, String label) {
        return OutboundUrlPolicy.validate(url, allowPrivate, label);
    }
}
