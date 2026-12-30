package io.github.xiaou61.plugento.kernel.security;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 出站 Webhook URL 校验（ADR-0070）：仅 http/https、禁止内嵌用户名口令；
 * 默认拒绝回环/私网/链路本地/CGNAT/IPv6 ULA/多播等非公网地址（PLUGENTO_OUTBOUND_WEBHOOK_ALLOW_PRIVATE=true 可放行）。
 * 校验发生在保存与每次投递前（DNS 重绑定防护依赖校验与连接间时间窗，见 ADR 已知限制）。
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
        String value = url == null ? "" : url.trim();
        if (value.isEmpty() || value.length() > 1000) {
            throw new IllegalArgumentException("Webhook URL 不能为空且不超过 1000 字符");
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Webhook URL 不合法");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new IllegalArgumentException("Webhook URL 仅支持 http/https");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("Webhook URL 缺少主机名");
        }
        if (uri.getUserInfo() != null) {
            throw new IllegalArgumentException("Webhook URL 不能包含用户名或口令");
        }
        if (!allowPrivate) {
            InetAddress[] addresses;
            try {
                addresses = InetAddress.getAllByName(host);
            } catch (UnknownHostException e) {
                throw new IllegalArgumentException("Webhook URL 主机无法解析");
            }
            for (InetAddress address : addresses) {
                if (isBlocked(address)) {
                    throw new IllegalArgumentException("Webhook URL 不能指向回环、内网或链路本地地址");
                }
            }
        }
        return value;
    }

    private static boolean isBlocked(InetAddress address) {
        if (address.isLoopbackAddress() || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isAnyLocalAddress() || address.isMulticastAddress()) {
            return true;
        }
        byte[] b = address.getAddress();
        if (b.length == 16) {
            // IPv4 映射/兼容地址（::ffff:a.b.c.d）按 IPv4 规则再判一次
            boolean prefixZero = true;
            for (int i = 0; i < 10; i++) {
                if (b[i] != 0) {
                    prefixZero = false;
                    break;
                }
            }
            if (prefixZero && ((b[10] == (byte) 0xff && b[11] == (byte) 0xff) || (b[10] == 0 && b[11] == 0))) {
                return isBlockedV4(b[12] & 0xff, b[13] & 0xff, b[14] & 0xff);
            }
            int first = b[0] & 0xff;
            return (first & 0xfe) == 0xfc; // fc00::/7 唯一本地地址（ULA）
        }
        return isBlockedV4(b[0] & 0xff, b[1] & 0xff, b.length > 2 ? b[2] & 0xff : 0);
    }

    private static boolean isBlockedV4(int a0, int a1, int a2) {
        return a0 == 0 // 0.0.0.0/8
                || a0 == 10 // 10.0.0.0/8
                || a0 == 127 // 127.0.0.0/8
                || (a0 == 100 && a1 >= 64 && a1 <= 127) // 100.64.0.0/10 CGNAT
                || (a0 == 169 && a1 == 254) // 169.254.0.0/16 链路本地（含云元数据）
                || (a0 == 172 && a1 >= 16 && a1 <= 31) // 172.16.0.0/12
                || (a0 == 192 && a1 == 168) // 192.168.0.0/16
                || (a0 == 198 && (a1 == 18 || a1 == 19)) // 198.18.0.0/15 基准测试
                || (a0 == 192 && a1 == 0 && a2 == 0) // 192.0.0.0/24
                || a0 >= 224; // 多播/保留/广播
    }
}
