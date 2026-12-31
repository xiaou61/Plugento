package io.github.xiaou61.plugento.kernel.identity;

import io.github.xiaou61.plugento.common.util.Utils;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 紧凑 JWS（ES256）形式的 agent_token 编解码，用于可选的 AAuth 草案兼容：
 * header 带 kid / typ，payload 携带 sub（agent:id）、aud、iss、iat、exp、jti、workspace_id、agent_id。
 */
public final class AgentTokenJwt {

    public static final String TYP = "agent_token+jwt";

    public record Decoded(Map<String, Object> header, Map<String, Object> payload, String signingInput,
            byte[] signature) {
        public String kid() {
            Object kid = header.get("kid");
            return kid == null ? null : String.valueOf(kid);
        }
    }

    private AgentTokenJwt() {}

    public static String mint(String kid, Map<String, Object> claims, PrivateKey privateKey) {
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "ES256");
        header.put("typ", TYP);
        header.put("kid", kid);
        String signingInput = EcJose.base64Url(Utils.stringify(header).getBytes(StandardCharsets.UTF_8)) + "."
                + EcJose.base64Url(Utils.stringify(claims).getBytes(StandardCharsets.UTF_8));
        byte[] signature = EcJose.signP1363(privateKey, signingInput.getBytes(StandardCharsets.US_ASCII));
        return signingInput + "." + EcJose.base64Url(signature);
    }

    public static Decoded decode(String token) {
        if (token == null) {
            throw new IllegalArgumentException("agent_token 为空");
        }
        String[] parts = token.trim().split("\\.");
        if (parts.length != 3) {
            throw new IllegalArgumentException("agent_token 格式无效");
        }
        try {
            Map<String, Object> header = parseJson(Base64.getUrlDecoder().decode(parts[0]));
            Map<String, Object> payload = parseJson(Base64.getUrlDecoder().decode(parts[1]));
            byte[] signature = Base64.getUrlDecoder().decode(parts[2]);
            if (!"ES256".equals(header.get("alg"))) {
                throw new IllegalArgumentException("agent_token 签名算法不受支持");
            }
            return new Decoded(header, payload, parts[0] + "." + parts[1], signature);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("agent_token 解析失败");
        }
    }

    public static boolean verifySignature(Decoded decoded, PublicKey publicKey) {
        if (decoded == null || publicKey == null) {
            return false;
        }
        return EcJose.verifyP1363(publicKey, decoded.signingInput().getBytes(StandardCharsets.US_ASCII),
                decoded.signature());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseJson(byte[] bytes) {
        Object parsed = Utils.jsonMapper().readValue(bytes, Map.class);
        if (!(parsed instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("agent_token 载荷不是 JSON 对象");
        }
        return (Map<String, Object>) map;
    }
}
