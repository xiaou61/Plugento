package io.github.xiaou61.plugento.kernel.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.interfaces.ECPublicKey;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** HTTP Message Signatures（RFC 9421，ES256 + Content-Digest）与 JWK 编解码单元测试。 */
class HttpMessageSignaturesTest {

    private static final String URI = "http://127.0.0.1:9100/v1/mcp/tools/call";

    @Test
    @DisplayName("签名 → 公钥（经 JWK）校验通过；篡改 body / 头即失败")
    void signAndVerifyRoundTrip() {
        KeyPair keyPair = EcJose.generateKeyPair();
        ECPublicKey publicKey = (ECPublicKey) keyPair.getPublic();
        Map<String, Object> jwk = HttpMessageSignatures.toJwk(publicKey, "agk_test");
        ECPublicKey fromJwk = HttpMessageSignatures.publicKeyFromJwk(jwk);
        assertThat(jwk).containsEntry("kty", "EC").containsEntry("crv", "P-256")
                .containsEntry("alg", "ES256").containsEntry("kid", "agk_test");
        assertThat(fromJwk.getEncoded()).isEqualTo(publicKey.getEncoded());

        byte[] body = "{\"hello\":\"world\"}".getBytes(StandardCharsets.UTF_8);
        Map<String, String> extra = new LinkedHashMap<>();
        extra.put("content-type", "application/json");
        extra.put("agent-delegation", "eyJodW1hbiI6e319");
        HttpMessageSignatures.Signed signed = HttpMessageSignatures.sign("POST", URI, body, extra,
                "agk_test", keyPair.getPrivate(), Instant.ofEpochSecond(1_800_000_000L));

        assertThat(signed.contentDigest()).startsWith("sha-256=:").endsWith(":");
        assertThat(signed.signatureInput()).startsWith(
                "sig1=(\"@method\" \"@target-uri\" \"content-digest\" \"agent-delegation\" \"content-type\");created=1800000000;keyid=\"agk_test\";alg=\"ES256\";tag=\"plugento-agent-identity\"");
        assertThat(signed.signature()).startsWith("sig1=:").endsWith(":");
        assertThat(signed.signatureBase()).startsWith("\"@method\": POST\n\"@target-uri\": " + URI + "\n");
        assertThat(signed.signatureBase()).contains("\"@signature-params\": (\"@method\" \"@target-uri\" \"content-digest\"");

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Digest", signed.contentDigest());
        headers.put("Signature-Input", signed.signatureInput());
        headers.put("Signature", signed.signature());
        headers.put("Content-Type", "application/json");
        headers.put("Agent-Delegation", "eyJodW1hbiI6e319");
        assertThat(HttpMessageSignatures.verify("POST", URI, headers, fromJwk)).isTrue();

        // 篡改 body → Content-Digest 变化 → 验签失败
        Map<String, String> tamperedBody = new LinkedHashMap<>(headers);
        tamperedBody.put("Content-Digest", HttpMessageSignatures.contentDigest("tampered".getBytes()));
        assertThat(HttpMessageSignatures.verify("POST", URI, tamperedBody, fromJwk)).isFalse();
        // 篡改委托链头 → 验签失败
        Map<String, String> tamperedDelegation = new LinkedHashMap<>(headers);
        tamperedDelegation.put("Agent-Delegation", "eyJhZ2VudCI6MX0");
        assertThat(HttpMessageSignatures.verify("POST", URI, tamperedDelegation, fromJwk)).isFalse();
        // 篡改方法 → 验签失败
        assertThat(HttpMessageSignatures.verify("GET", URI, headers, fromJwk)).isFalse();
    }

    @Test
    @DisplayName("Content-Digest 符合 RFC 9530 sha-256 结构")
    void contentDigestFormat() {
        String digest = HttpMessageSignatures.contentDigest("abc".getBytes(StandardCharsets.UTF_8));
        assertThat(digest).isEqualTo("sha-256=:ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAFa0=:");
    }

    @Test
    @DisplayName("无附加头时签名基只覆盖基础组件")
    void signWithoutExtraHeaders() {
        KeyPair keyPair = EcJose.generateKeyPair();
        HttpMessageSignatures.Signed signed = HttpMessageSignatures.sign("POST", URI, new byte[0], Map.of(),
                "agk_basic", keyPair.getPrivate(), Instant.ofEpochSecond(1_800_000_000L));
        assertThat(signed.signatureInput()).startsWith(
                "sig1=(\"@method\" \"@target-uri\" \"content-digest\");created=");
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Digest", signed.contentDigest());
        headers.put("Signature-Input", signed.signatureInput());
        headers.put("Signature", signed.signature());
        assertThat(HttpMessageSignatures.verify("POST", URI, headers,
                (ECPublicKey) keyPair.getPublic())).isTrue();
    }
}
