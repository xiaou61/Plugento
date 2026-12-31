package io.github.xiaou61.plugento.kernel.identity;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.ECPublicKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * HTTP Message Signatures（RFC 9421）最小实现：ES256 + Content-Digest（RFC 9530），
 * 覆盖 {@code @method}、{@code @target-uri}、{@code content-digest} 与调用方指定的附加头。
 * 仅服务于 Plugento Agent 工作负载身份的出站签名与校验，不追求 RFC 全文覆盖。
 */
public final class HttpMessageSignatures {

    public static final String LABEL = "sig1";
    public static final String TAG = "plugento-agent-identity";
    public static final String ALG = "ES256";
    public static final String HEADER_CONTENT_DIGEST = "Content-Digest";
    public static final String HEADER_SIGNATURE_INPUT = "Signature-Input";
    public static final String HEADER_SIGNATURE = "Signature";
    public static final String HEADER_AGENT_IDENTITY = "Agent-Identity";
    public static final String HEADER_AGENT_DELEGATION = "Agent-Delegation";
    public static final List<String> BASE_COMPONENTS = List.of("@method", "@target-uri", "content-digest");

    public record Signed(String signatureInput, String signature, String contentDigest, String signatureBase) {}

    private HttpMessageSignatures() {}

    /** 生成签名头；extraHeaders 的键为头名（任意大小写），值会按小写名参与签名并原样写入签名基。 */
    public static Signed sign(String method, String targetUri, byte[] body, Map<String, String> extraHeaders,
            String kid, PrivateKey privateKey, Instant created) {
        String contentDigest = contentDigest(body == null ? new byte[0] : body);
        Map<String, String> headers = new TreeMap<>();
        if (extraHeaders != null) {
            for (Map.Entry<String, String> entry : extraHeaders.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) {
                    continue;
                }
                String name = entry.getKey().trim().toLowerCase(Locale.ROOT);
                if (name.isEmpty() || BASE_COMPONENTS.contains(name)) {
                    continue;
                }
                headers.put(name, entry.getValue());
            }
        }
        List<String> components = new ArrayList<>(BASE_COMPONENTS);
        components.addAll(headers.keySet());
        StringBuilder params = new StringBuilder();
        params.append('(');
        for (int i = 0; i < components.size(); i++) {
            if (i > 0) {
                params.append(' ');
            }
            params.append('"').append(components.get(i)).append('"');
        }
        params.append(')');
        params.append(";created=").append(created.getEpochSecond());
        params.append(";keyid=\"").append(kid).append("\"");
        params.append(";alg=\"").append(ALG).append("\"");
        params.append(";tag=\"").append(TAG).append("\"");

        String signatureBase = signatureBase(method, targetUri, contentDigest, headers, components,
                params.toString());
        byte[] signature = EcJose.signP1363(privateKey, signatureBase.getBytes(StandardCharsets.UTF_8));
        String signatureInput = LABEL + "=" + params;
        String signatureHeader = LABEL + "=:" + Base64.getEncoder().encodeToString(signature) + ":";
        return new Signed(signatureInput, signatureHeader, contentDigest, signatureBase);
    }

    /** 校验请求上的 sig1 签名（覆盖组件值取自 headers，键大小写不敏感）。 */
    public static boolean verify(String method, String targetUri, Map<String, String> headers, PublicKey publicKey) {
        if (headers == null || publicKey == null) {
            return false;
        }
        String signatureInputHeader = header(headers, HEADER_SIGNATURE_INPUT);
        String signatureHeader = header(headers, HEADER_SIGNATURE);
        if (signatureInputHeader == null || signatureHeader == null) {
            return false;
        }
        String inputValue = signatureInputHeader.trim();
        String prefix = LABEL + "=";
        if (!inputValue.startsWith(prefix)) {
            int index = inputValue.indexOf(prefix);
            if (index < 0) {
                return false;
            }
            inputValue = inputValue.substring(index);
        }
        String params = inputValue.substring(prefix.length()).trim();
        int close = params.indexOf(')');
        if (!params.startsWith("(") || close < 0) {
            return false;
        }
        String componentList = params.substring(1, close).trim();
        List<String> components = new ArrayList<>();
        if (!componentList.isEmpty()) {
            for (String raw : componentList.split("\\s+")) {
                String name = raw.trim();
                if (name.startsWith("\"") && name.endsWith("\"") && name.length() >= 2) {
                    name = name.substring(1, name.length() - 1);
                }
                components.add(name.toLowerCase(Locale.ROOT));
            }
        }
        String paramText = params.substring(close + 1);
        Map<String, String> resolved = new LinkedHashMap<>();
        for (String component : components) {
            String value = componentValue(component, method, targetUri, headers);
            if (value == null) {
                return false;
            }
            resolved.put(component, value);
        }
        String base = signatureBase(method, targetUri, resolved.get("content-digest"), resolved, components,
                "(" + componentList + ")" + paramText);
        String signatureValue = signatureHeader.trim();
        int sigIndex = signatureValue.indexOf(prefix);
        if (sigIndex < 0) {
            return false;
        }
        String encoded = signatureValue.substring(sigIndex + prefix.length()).trim();
        if (encoded.startsWith(":") && encoded.endsWith(":") && encoded.length() >= 2) {
            encoded = encoded.substring(1, encoded.length() - 1);
        }
        try {
            byte[] signature = Base64.getDecoder().decode(encoded);
            return EcJose.verifyP1363(publicKey, base.getBytes(StandardCharsets.UTF_8), signature);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public static String contentDigest(byte[] body) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(body);
            return "sha-256=:" + Base64.getEncoder().encodeToString(digest) + ":";
        } catch (Exception e) {
            throw new IllegalStateException("计算 Content-Digest 失败", e);
        }
    }

    /** 生成 ES256 公钥 JWK（kid / use / alg 齐全，x/y 为无填充 base64url）。 */
    public static Map<String, Object> toJwk(ECPublicKey key, String kid) {
        Map<String, Object> jwk = new LinkedHashMap<>();
        jwk.put("kty", "EC");
        jwk.put("crv", "P-256");
        jwk.put("x", EcJose.base64Url(EcJose.coordinate(key.getW(), true)));
        jwk.put("y", EcJose.base64Url(EcJose.coordinate(key.getW(), false)));
        jwk.put("kid", kid);
        jwk.put("use", "sig");
        jwk.put("alg", ALG);
        return jwk;
    }

    public static ECPublicKey publicKeyFromJwk(Map<String, Object> jwk) {
        if (jwk == null) {
            throw new IllegalArgumentException("缺少公钥 JWK");
        }
        if (!"EC".equals(String.valueOf(jwk.get("kty"))) || !"P-256".equals(String.valueOf(jwk.get("crv")))) {
            throw new IllegalArgumentException("仅支持 EC P-256 公钥");
        }
        byte[] x = EcJose.base64UrlDecode(String.valueOf(jwk.get("x")));
        byte[] y = EcJose.base64UrlDecode(String.valueOf(jwk.get("y")));
        return EcJose.publicKeyFromCoordinates(x, y);
    }

    private static String signatureBase(String method, String targetUri, String contentDigest,
            Map<String, String> headerValues, List<String> components, String signatureParams) {
        StringBuilder base = new StringBuilder();
        for (String component : components) {
            base.append('"').append(component).append("\": ")
                    .append(componentValue(component, method, targetUri, headerValues, contentDigest))
                    .append('\n');
        }
        base.append("\"@signature-params\": ").append(signatureParams);
        return base.toString();
    }

    private static String componentValue(String component, String method, String targetUri, Map<String, String> headers) {
        return componentValue(component, method, targetUri, headers, header(headers, "content-digest"));
    }

    private static String componentValue(String component, String method, String targetUri,
            Map<String, String> headers, String contentDigest) {
        switch (component) {
            case "@method":
                return method == null ? null : method.toUpperCase(Locale.ROOT);
            case "@target-uri":
                return targetUri;
            case "content-digest":
                return contentDigest;
            default:
                break;
        }
        if (component.startsWith("@")) {
            URI uri;
            try {
                uri = URI.create(targetUri);
            } catch (RuntimeException e) {
                return null;
            }
            return switch (component) {
                case "@scheme" -> uri.getScheme() == null ? null : uri.getScheme().toLowerCase(Locale.ROOT);
                case "@authority" -> uri.getAuthority() == null ? null : uri.getAuthority().toLowerCase(Locale.ROOT);
                case "@path" -> uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
                case "@query" -> uri.getRawQuery() == null ? "?" : "?" + uri.getRawQuery();
                default -> null;
            };
        }
        return header(headers, component);
    }

    private static String header(Map<String, String> headers, String name) {
        if (headers == null) {
            return null;
        }
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue() == null ? null : entry.getValue().trim();
            }
        }
        return null;
    }
}
