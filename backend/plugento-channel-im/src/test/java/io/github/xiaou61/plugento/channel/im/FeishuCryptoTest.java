package io.github.xiaou61.plugento.channel.im;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FeishuCryptoTest {

    @Test
    @DisplayName("飞书回调：AES-256-CBC 加解密与 X-Lark-Signature 校验")
    void encryptsDecryptsAndVerifiesSignature() {
        String key = "test-encrypt-key";
        String plain = "{\"challenge\":\"abc\",\"token\":\"t\"}";
        String encrypted = FeishuCrypto.encrypt(key, plain);
        assertThat(encrypted).isNotEqualTo(plain);
        assertThat(FeishuCrypto.decrypt(key, encrypted)).isEqualTo(plain);
        assertThat(FeishuCrypto.encrypt(key, plain)).isNotEqualTo(encrypted);

        String sig = FeishuCrypto.signature("1700000000", "nonce", key, "{\"encrypt\":\"x\"}");
        assertThat(FeishuCrypto.verify("1700000000", "nonce", key, "{\"encrypt\":\"x\"}", sig)).isTrue();
        assertThat(FeishuCrypto.verify("1700000000", "nonce", key, "{\"encrypt\":\"y\"}", sig)).isFalse();
        assertThat(FeishuCrypto.verify("1700000000", "nonce", "", "body", "")).isTrue();
    }

    @Test
    @DisplayName("钉钉回调签名校验：timestamp+\\n+signingSecret 的 HmacSHA256")
    void verifiesDingTalkSign() throws Exception {
        String ts = "1700000000";
        String secret = "dt-secret";
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"));
        String raw = java.util.Base64.getEncoder().encodeToString(
                mac.doFinal((ts + "\n" + secret).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertThat(ImChannelService.verifyDingTalkSign(ts, secret, raw)).isTrue();
        assertThat(ImChannelService.verifyDingTalkSign(ts, secret, "bad")).isFalse();
        assertThat(ImChannelService.verifyDingTalkSign(ts, "", "")).isTrue();
    }
}
