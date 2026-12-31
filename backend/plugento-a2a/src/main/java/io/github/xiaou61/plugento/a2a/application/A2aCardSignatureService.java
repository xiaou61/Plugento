package io.github.xiaou61.plugento.a2a.application;

import io.github.xiaou61.plugento.common.util.Utils;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.security.AlgorithmParameters;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * A2A Agent Card JWS 签名/验签（ADR-0099）：
 * 签名：RS256（PKCS#8 PEM RSA 私钥，PLUGENTO_A2A_AGENT_CARD_SIGNING_KEY），保护头含 alg/typ/kid/jku，
 * 同时对规范化 JSON（RFC 8785 风格，忽略 signatures）签名，并发布 JWKS；
 * 验签（登记远程 Agent 时）：支持 RS256 / ES256，按保护头 jku 拉取 JWKS 并以 kid 选公钥。
 */
public class A2aCardSignatureService {

    public static final String KID = "plugento-a2a";

    private final RSAPrivateCrtKey signingKey;

    public A2aCardSignatureService(String signingKeyPem) {
        this.signingKey = parseRsaPrivateKey(signingKeyPem);
    }

    public boolean enabled() {
        return signingKey != null;
    }

    public Map<String, Object> sign(Map<String, Object> card, String baseUrl) {
        if (signingKey == null) {
            return card;
        }
        Map<String, Object> unsigned = new LinkedHashMap<>(card);
        unsigned.remove("signatures");
        String payload = A2aJson.canonical(unsigned);
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "RS256");
        header.put("typ", "JOSE");
        header.put("kid", KID);
        if (baseUrl != null && !baseUrl.isBlank()) {
            header.put("jku", trimTrailingSlash(baseUrl) + "/api/v1/a2a/jwks.json");
        }
        String protectedJson = A2aJson.canonical(header);
        String protectedB64 = A2aJson.base64Url(protectedJson.getBytes(StandardCharsets.UTF_8));
        String payloadB64 = A2aJson.base64Url(payload.getBytes(StandardCharsets.UTF_8));
        try {
            Signature signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(signingKey);
            signer.update((protectedB64 + "." + payloadB64).getBytes(StandardCharsets.US_ASCII));
            byte[] signature = signer.sign();
            Map<String, Object> signatureMap = new LinkedHashMap<>();
            signatureMap.put("protected", protectedB64);
            signatureMap.put("signature", A2aJson.base64Url(signature));
            Map<String, Object> signed = new LinkedHashMap<>(card);
            signed.put("signatures", new ArrayList<>(List.of(signatureMap)));
            return signed;
        } catch (Exception e) {
            throw new IllegalStateException("Agent Card 签名失败：" + Utils.errorMessage(e, 120), e);
        }
    }

    public Map<String, Object> jwks() {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Object> keys = new ArrayList<>();
        if (signingKey != null) {
            Map<String, Object> jwk = new LinkedHashMap<>();
            jwk.put("kty", "RSA");
            jwk.put("use", "sig");
            jwk.put("alg", "RS256");
            jwk.put("kid", KID);
            jwk.put("n", A2aJson.base64Url(unsignedBytes(signingKey.getModulus())));
            jwk.put("e", A2aJson.base64Url(unsignedBytes(signingKey.getPublicExponent())));
            keys.add(jwk);
        }
        out.put("keys", keys);
        return out;
    }

    /** 远程 Agent Card 带 signatures 时必须至少一个可验证；无 signatures 直接放行。 */
    public static void verifyOrThrow(Map<String, Object> card, Function<String, String> jwksFetcher) {
        Object sigsObj = card == null ? null : card.get("signatures");
        if (!(sigsObj instanceof List<?> sigs) || sigs.isEmpty()) {
            return;
        }
        Map<String, Object> unsigned = new LinkedHashMap<>(card);
        unsigned.remove("signatures");
        String payloadB64 = A2aJson.base64Url(A2aJson.canonical(unsigned).getBytes(StandardCharsets.UTF_8));
        String lastError = "未找到可验证的签名";
        for (Object item : sigs) {
            Map<String, Object> sig = A2aJson.map(item);
            if (sig == null) {
                continue;
            }
            String protectedB64 = A2aJson.text(sig, "protected");
            String signatureB64 = A2aJson.text(sig, "signature");
            if (protectedB64 == null || protectedB64.isBlank() || signatureB64 == null || signatureB64.isBlank()) {
                continue;
            }
            try {
                Map<String, Object> header = A2aJson.map(Utils.jsonMapper().readValue(
                        A2aJson.decodeBase64UrlToString(protectedB64), Object.class));
                String alg = A2aJson.text(header, "alg");
                String kid = A2aJson.text(header, "kid");
                String jku = A2aJson.text(header, "jku");
                if (!"RS256".equals(alg) && !"ES256".equals(alg)) {
                    lastError = "不支持的签名算法：" + alg;
                    continue;
                }
                if (jku == null || jku.isBlank()) {
                    lastError = "签名保护头缺少 jku";
                    continue;
                }
                String jwksJson = jwksFetcher.apply(jku);
                Map<String, Object> jwks = A2aJson.map(Utils.jsonMapper().readValue(jwksJson, Object.class));
                List<Object> keys = jwks == null ? null : A2aJson.list(jwks.get("keys"));
                if (keys == null) {
                    lastError = "JWKS 缺少 keys";
                    continue;
                }
                PublicKey publicKey = null;
                for (Object keyObj : keys) {
                    Map<String, Object> keyMap = A2aJson.map(keyObj);
                    if (keyMap == null) {
                        continue;
                    }
                    String keyKid = A2aJson.text(keyMap, "kid");
                    if (kid != null && kid.equals(keyKid)) {
                        publicKey = buildPublicKey(keyMap, alg);
                        break;
                    }
                }
                if (publicKey == null) {
                    lastError = "JWKS 未找到匹配 kid=" + kid + " 的公钥";
                    continue;
                }
                if (verifySignature(alg, publicKey, protectedB64 + "." + payloadB64,
                        A2aJson.decodeBase64Url(signatureB64))) {
                    return;
                }
                lastError = "签名值与规范化的 Agent Card 不匹配";
            } catch (Exception e) {
                lastError = "签名校验异常：" + Utils.errorMessage(e, 120);
            }
        }
        throw new IllegalArgumentException("Agent Card 签名校验失败：" + lastError);
    }

    private static boolean verifySignature(String alg, PublicKey key, String signingInput, byte[] signature)
            throws Exception {
        Signature verifier = "ES256".equals(alg)
                ? Signature.getInstance("SHA256withECDSAinP1363Format")
                : Signature.getInstance("SHA256withRSA");
        verifier.initVerify(key);
        verifier.update(signingInput.getBytes(StandardCharsets.US_ASCII));
        return verifier.verify(signature);
    }

    private static PublicKey buildPublicKey(Map<String, Object> jwk, String alg) {
        try {
            KeyFactory factory = KeyFactory.getInstance("ES256".equals(alg) ? "EC" : "RSA");
            if ("ES256".equals(alg)) {
                String x = A2aJson.text(jwk, "x");
                String y = A2aJson.text(jwk, "y");
                if (x == null || y == null) {
                    return null;
                }
                AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
                parameters.init(new ECGenParameterSpec("secp256r1"));
                ECParameterSpec spec = parameters.getParameterSpec(ECParameterSpec.class);
                ECPoint point = new ECPoint(new BigInteger(1, A2aJson.decodeBase64Url(x)),
                        new BigInteger(1, A2aJson.decodeBase64Url(y)));
                ECPublicKey publicKey = (ECPublicKey) factory.generatePublic(new ECPublicKeySpec(point, spec));
                return publicKey;
            }
            String n = A2aJson.text(jwk, "n");
            String e = A2aJson.text(jwk, "e");
            if (n == null || e == null) {
                return null;
            }
            RSAPublicKey publicKey = (RSAPublicKey) factory.generatePublic(new RSAPublicKeySpec(
                    new BigInteger(1, A2aJson.decodeBase64Url(n)), new BigInteger(1, A2aJson.decodeBase64Url(e))));
            return publicKey;
        } catch (Exception e) {
            return null;
        }
    }

    private static RSAPrivateCrtKey parseRsaPrivateKey(String pem) {
        if (pem == null || pem.isBlank()) {
            return null;
        }
        try {
            String cleaned = pem.replace("\\n", "\n")
                    .replaceAll("-----BEGIN [A-Z0-9 ]+-----", "")
                    .replaceAll("-----END [A-Z0-9 ]+-----", "")
                    .replaceAll("\\s+", "");
            byte[] der = Base64.getDecoder().decode(cleaned);
            PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
            if (!(key instanceof RSAPrivateCrtKey crtKey)) {
                throw new IllegalStateException("私钥不是 RSA CRT 格式");
            }
            return crtKey;
        } catch (Exception e) {
            throw new IllegalStateException("A2A Agent Card 签名私钥无效（需 PKCS#8 PEM RSA 私钥）："
                    + Utils.errorMessage(e, 120), e);
        }
    }

    private static byte[] unsignedBytes(BigInteger value) {
        byte[] bytes = value.toByteArray();
        int offset = 0;
        while (offset < bytes.length - 1 && bytes[offset] == 0) {
            offset++;
        }
        byte[] out = new byte[bytes.length - offset];
        System.arraycopy(bytes, offset, out, 0, out.length);
        return out;
    }

    private static String trimTrailingSlash(String value) {
        String out = value;
        while (out.endsWith("/")) {
            out = out.substring(0, out.length() - 1);
        }
        return out;
    }
}
