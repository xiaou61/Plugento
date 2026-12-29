package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.xiaou61.plugento.config.StartupConfigValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 启动配置校验（ADR-0066）：缺少 PLUGENTO_SECRET_KEY 默认 fail-fast，本地 dev 显式放行。 */
class StartupConfigValidatorTest {

    @Test
    @DisplayName("未配置密钥且未放行时启动失败")
    void failsFastWhenSecretMissing() {
        StartupConfigValidator validator = new StartupConfigValidator("", false);
        assertThatThrownBy(() -> validator.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PLUGENTO_SECRET_KEY");
    }

    @Test
    @DisplayName("本地开发显式放行或已配置密钥时启动通过")
    void passesWhenAllowedOrConfigured() {
        assertThatCode(() -> new StartupConfigValidator("", true).run(null)).doesNotThrowAnyException();
        assertThatCode(() -> new StartupConfigValidator("test-only-secret-key-0123456789", false).run(null))
                .doesNotThrowAnyException();
    }
}
