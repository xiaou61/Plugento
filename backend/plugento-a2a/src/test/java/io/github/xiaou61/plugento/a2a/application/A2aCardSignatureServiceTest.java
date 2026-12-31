package io.github.xiaou61.plugento.a2a.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.xiaou61.plugento.common.util.Utils;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class A2aCardSignatureServiceTest {

    private static String rsaPem() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        String body = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(pair.getPrivate().getEncoded());
        return "-----BEGIN PRIVATE KEY-----\n" + body + "\n-----END PRIVATE KEY-----";
    }

    private static Map<String, Object> card() {
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("name", "Demo Agent");
        card.put("description", "demo");
        card.put("version", "1.0.0");
        card.put("supportedInterfaces", List.of(Map.of("url", "https://example.test/a2a",
                "protocolBinding", "HTTP+JSON", "protocolVersion", "1.0")));
        card.put("defaultInputModes", List.of("text/plain"));
        card.put("defaultOutputModes", List.of("text/plain"));
        card.put("skills", List.of(Map.of("id", "s1", "name", "S1", "description", "d", "tags", List.of("t"))));
        return card;
    }

    @Test
    @DisplayName("RS256 签名 + JWKS 发布 + 验签通过；篡改卡片验签失败")
    void signAndVerifyRs256() throws Exception {
        A2aCardSignatureService service = new A2aCardSignatureService(rsaPem());
        assertThat(service.enabled()).isTrue();

        Map<String, Object> signed = service.sign(card(), "https://plugento.test/");
        List<?> signatures = (List<?>) signed.get("signatures");
        assertThat(signatures).hasSize(1);
        Map<?, ?> signature = (Map<?, ?>) signatures.get(0);
        Map<?, ?> header = (Map<?, ?>) Utils.jsonMapper().readValue(
                A2aJson.decodeBase64UrlToString(String.valueOf(signature.get("protected"))), Object.class);
        assertThat(header.get("alg")).isEqualTo("RS256");
        assertThat(header.get("kid")).isEqualTo(A2aCardSignatureService.KID);
        assertThat(header.get("jku")).isEqualTo("https://plugento.test/api/v1/a2a/jwks.json");

        Map<String, Object> jwks = service.jwks();
        List<?> keys = (List<?>) jwks.get("keys");
        assertThat(keys).hasSize(1);
        Map<?, ?> jwk = (Map<?, ?>) keys.get(0);
        assertThat(jwk.get("kty")).isEqualTo("RSA");
        assertThat(jwk.get("kid")).isEqualTo(A2aCardSignatureService.KID);

        A2aCardSignatureService.verifyOrThrow(signed, jku -> Utils.stringify(jwks));

        // 篡改名称后签名不再匹配
        Map<String, Object> tampered = new LinkedHashMap<>(signed);
        tampered.put("name", "Evil Agent");
        assertThatThrownBy(() -> A2aCardSignatureService.verifyOrThrow(tampered, jku -> Utils.stringify(jwks)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("签名校验失败");
    }

    @Test
    @DisplayName("未配置签名密钥：卡片不签名、JWKS 为空")
    void unsignedWhenNoKey() {
        A2aCardSignatureService service = new A2aCardSignatureService("");
        assertThat(service.enabled()).isFalse();
        Map<String, Object> card = card();
        assertThat(service.sign(card, "https://plugento.test")).isSameAs(card);
        assertThat(service.jwks()).containsEntry("keys", List.of());
    }

    @Test
    @DisplayName("ES256 远程签名验签：按 jku 拉取 JWKS 并用 kid 选公钥；无签名直接放行")
    void verifyEs256() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair pair = generator.generateKeyPair();
        ECPublicKey publicKey = (ECPublicKey) pair.getPublic();

        Map<String, Object> card = card();
        String payload = A2aJson.canonical(card);
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "ES256");
        header.put("typ", "JOSE");
        header.put("kid", "peer-key-1");
        header.put("jku", "https://peer.test/jwks.json");
        String protectedB64 = A2aJson.base64Url(A2aJson.canonical(header).getBytes(StandardCharsets.UTF_8));
        String payloadB64 = A2aJson.base64Url(payload.getBytes(StandardCharsets.UTF_8));
        Signature signer = Signature.getInstance("SHA256withECDSAinP1363Format");
        signer.initSign(pair.getPrivate());
        signer.update((protectedB64 + "." + payloadB64).getBytes(StandardCharsets.US_ASCII));
        Map<String, Object> sig = new LinkedHashMap<>();
        sig.put("protected", protectedB64);
        sig.put("signature", A2aJson.base64Url(signer.sign()));
        card.put("signatures", new ArrayList<>(List.of(sig)));

        Map<String, Object> jwk = new LinkedHashMap<>();
        jwk.put("kty", "EC");
        jwk.put("crv", "P-256");
        jwk.put("kid", "peer-key-1");
        jwk.put("x", A2aJson.base64Url(unsigned(publicKey.getW().getAffineX())));
        jwk.put("y", A2aJson.base64Url(unsigned(publicKey.getW().getAffineY())));
        String jwksJson = Utils.stringify(Map.of("keys", List.of(jwk)));

        A2aCardSignatureService.verifyOrThrow(card, jku -> {
            assertThat(jku).isEqualTo("https://peer.test/jwks.json");
            return jwksJson;
        });

        card.put("description", "changed");
        assertThatThrownBy(() -> A2aCardSignatureService.verifyOrThrow(card, jku -> jwksJson))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("JWKS 公钥与私钥模数一致（可重建 RSAPublicKey 验证签名）")
    void jwksMatchesKey() throws Exception {
        A2aCardSignatureService service = new A2aCardSignatureService(rsaPem());
        Map<String, Object> signed = service.sign(card(), "https://plugento.test");
        Map<?, ?> jwk = (Map<?, ?>) ((List<?>) service.jwks().get("keys")).get(0);
        BigInteger n = new BigInteger(1, A2aJson.decodeBase64Url(String.valueOf(jwk.get("n"))));
        BigInteger e = new BigInteger(1, A2aJson.decodeBase64Url(String.valueOf(jwk.get("e"))));
        RSAPublicKey publicKey = (RSAPublicKey) java.security.KeyFactory.getInstance("RSA")
                .generatePublic(new java.security.spec.RSAPublicKeySpec(n, e));
        assertThat(publicKey.getModulus().bitLength()).isEqualTo(2048);
        assertThat(e).isEqualTo(BigInteger.valueOf(65537));
        Map<?, ?> signature = (Map<?, ?>) ((List<?>) signed.get("signatures")).get(0);
        Map<String, Object> unsigned = new LinkedHashMap<>(signed);
        unsigned.remove("signatures");
        String payloadB64 = A2aJson.base64Url(A2aJson.canonical(unsigned).getBytes(StandardCharsets.UTF_8));
        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(publicKey);
        verifier.update((signature.get("protected") + "." + payloadB64).getBytes(StandardCharsets.US_ASCII));
        assertThat(verifier.verify(A2aJson.decodeBase64Url(String.valueOf(signature.get("signature"))))).isTrue();
    }

    private static byte[] unsigned(BigInteger value) {
        byte[] bytes = value.toByteArray();
        int offset = 0;
        while (offset < bytes.length - 1 && bytes[offset] == 0) {
            offset++;
        }
        byte[] out = new byte[bytes.length - offset];
        System.arraycopy(bytes, offset, out, 0, out.length);
        return out;
    }
}
