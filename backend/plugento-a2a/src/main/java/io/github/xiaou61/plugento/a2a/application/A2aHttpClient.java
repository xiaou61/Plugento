package io.github.xiaou61.plugento.a2a.application;

import io.github.xiaou61.plugento.a2a.config.A2aProperties;
import io.github.xiaou61.plugento.common.util.Utils;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 访问远程 A2A 服务的最小 HTTP 客户端（java.net.http，不跟随重定向）：
 * 仅 http/https、禁止内嵌口令；默认拒绝回环/私网/链路本地/CGNAT/IPv6 ULA 地址（PLUGENTO_A2A_ALLOW_PRIVATE=true 可放行），
 * 每次调用前校验 URL；响应体上限 2MB（与出站 Webhook 同口径的 SSRF 防护，ADR-0099）。
 */
@Component
public class A2aHttpClient {

    public static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;

    public record HttpResult(int status, String body) {}

    private final HttpClient client;
    private final Duration requestTimeout;
    private final boolean allowPrivate;

    public A2aHttpClient(A2aProperties properties) {
        this.allowPrivate = properties.allowPrivate();
        int seconds = properties.httpTimeoutSeconds();
        this.requestTimeout = Duration.ofSeconds(seconds);
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(Math.min(10, seconds)))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    public boolean allowPrivate() {
        return allowPrivate;
    }

    public String validateUrl(String url, String label) {
        return validate(url, allowPrivate, label);
    }

    /** 校验并返回去除首尾空白的 URL；不合法抛 IllegalArgumentException（400）。 */
    public static String validate(String url, boolean allowPrivate, String label) {
        String value = url == null ? "" : url.trim();
        if (value.isEmpty() || value.length() > 1000) {
            throw new IllegalArgumentException(label + " 不能为空且不超过 1000 字符");
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(label + " 不合法");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new IllegalArgumentException(label + " 仅支持 http/https");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException(label + " 缺少主机名");
        }
        if (uri.getUserInfo() != null) {
            throw new IllegalArgumentException(label + " 不能包含用户名或口令");
        }
        if (!allowPrivate) {
            InetAddress[] addresses;
            try {
                addresses = InetAddress.getAllByName(host);
            } catch (UnknownHostException e) {
                throw new IllegalArgumentException(label + " 主机无法解析");
            }
            for (InetAddress address : addresses) {
                if (isBlocked(address)) {
                    throw new IllegalArgumentException(label + " 不能指向回环、内网或链路本地地址");
                }
            }
        }
        return value;
    }

    /** 拼接远程 A2A interface URL 与协议相对路径（如 /message:send）。 */
    public static String resolve(String endpointUrl, String path) {
        String base = endpointUrl == null ? "" : endpointUrl.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + path;
    }

    public HttpResult get(String url, String label, Map<String, String> headers) {
        validateUrl(url, label);
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url.trim()))
                .timeout(requestTimeout)
                .header("Accept", "application/a2a+json, application/json")
                .GET();
        applyHeaders(builder, headers);
        return exchange(builder.build(), label);
    }

    public HttpResult post(String url, String label, String jsonBody, Map<String, String> headers) {
        validateUrl(url, label);
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url.trim()))
                .timeout(requestTimeout)
                .header("Accept", "application/a2a+json, application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody == null ? "{}" : jsonBody,
                        StandardCharsets.UTF_8));
        applyHeaders(builder, headers);
        return exchange(builder.build(), label);
    }

    private static void applyHeaders(HttpRequest.Builder builder, Map<String, String> headers) {
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                if (entry.getKey() == null || entry.getKey().isBlank() || entry.getValue() == null) {
                    continue;
                }
                builder.header(entry.getKey(), entry.getValue());
            }
        }
    }

    private HttpResult exchange(HttpRequest request, String label) {
        try {
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            byte[] body;
            try (InputStream in = response.body()) {
                body = in.readNBytes(MAX_RESPONSE_BYTES + 1);
            }
            if (body.length > MAX_RESPONSE_BYTES) {
                throw new IllegalStateException(label + " 响应过大（超过 2MB）");
            }
            return new HttpResult(response.statusCode(), new String(body, StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("调用远程 A2A 服务被中断：" + label);
        } catch (IOException e) {
            throw new IllegalStateException("请求远程 A2A 服务失败（" + label + "）：" + Utils.errorMessage(e, 200));
        }
    }

    private static boolean isBlocked(InetAddress address) {
        if (address.isLoopbackAddress() || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isAnyLocalAddress() || address.isMulticastAddress()) {
            return true;
        }
        byte[] b = address.getAddress();
        if (b.length == 16) {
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
            return (first & 0xfe) == 0xfc;
        }
        return isBlockedV4(b[0] & 0xff, b[1] & 0xff, b.length > 2 ? b[2] & 0xff : 0);
    }

    private static boolean isBlockedV4(int a0, int a1, int a2) {
        return a0 == 0
                || a0 == 10
                || a0 == 127
                || (a0 == 100 && a1 >= 64 && a1 <= 127)
                || (a0 == 169 && a1 == 254)
                || (a0 == 172 && a1 >= 16 && a1 <= 31)
                || (a0 == 192 && a1 == 168)
                || (a0 == 198 && (a1 == 18 || a1 == 19))
                || (a0 == 192 && a1 == 0 && a2 == 0)
                || a0 >= 224;
    }
}
