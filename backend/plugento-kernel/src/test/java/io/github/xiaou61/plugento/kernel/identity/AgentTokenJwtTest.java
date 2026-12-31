package io.github.xiaou61.plugento.kernel.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPair;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** agent_token（紧凑 JWS ES256，AAuth 草案兼容）编解码单测。 */
class AgentTokenJwtTest {

    @Test
    @DisplayName("签发 → 解码 → 验签；载荷与 kid 保持；篡改载荷验签失败")
    void mintDecodeVerify() {
        KeyPair keyPair = EcJose.generateKeyPair();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", "plugento");
        claims.put("sub", "agent:42");
        claims.put("aud", "mcp-gateway");
        claims.put("exp", 1_900_000_000L);
        claims.put("workspace_id", 1L);
        claims.put("agent_id", 42L);
        String token = AgentTokenJwt.mint("agk_abc", claims, keyPair.getPrivate());

        assertThat(token.split("\\.")).hasSize(3);
        AgentTokenJwt.Decoded decoded = AgentTokenJwt.decode(token);
        assertThat(decoded.kid()).isEqualTo("agk_abc");
        assertThat(decoded.header()).containsEntry("alg", "ES256").containsEntry("typ", "agent_token+jwt");
        assertThat(decoded.payload()).containsEntry("sub", "agent:42").containsEntry("agent_id", 42);
        assertThat(AgentTokenJwt.verifySignature(decoded, keyPair.getPublic())).isTrue();

        // 另一把密钥验签失败
        assertThat(AgentTokenJwt.verifySignature(decoded, EcJose.generateKeyPair().getPublic())).isFalse();

        // 篡改载荷（换 agent_id）验签失败
        String[] parts = token.split("\\.");
        String tamperedPayload = EcJose.base64Url(
                "{\"iss\":\"plugento\",\"sub\":\"agent:43\",\"agent_id\":43}".getBytes());
        AgentTokenJwt.Decoded tampered = AgentTokenJwt.decode(parts[0] + "." + tamperedPayload + "." + parts[2]);
        assertThat(AgentTokenJwt.verifySignature(tampered, keyPair.getPublic())).isFalse();
    }

    @Test
    @DisplayName("非法 token 抛出 IllegalArgumentException")
    void malformedToken() {
        assertThatThrownBy(() -> AgentTokenJwt.decode("not-a-jwt")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AgentTokenJwt.decode(null)).isInstanceOf(IllegalArgumentException.class);
    }
}
