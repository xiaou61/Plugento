package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.xiaou61.plugento.config.StartupConfigValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 启动配置校验（ADR-0066/0072）：缺少 PLUGENTO_SECRET_KEY 默认 fail-fast，本地 dev 显式放行；打印部署拓扑提示。 */
class StartupConfigValidatorTest {

    @Test
    @DisplayName("未配置密钥且未放行时启动失败")
    void failsFastWhenSecretMissing() {
        StartupConfigValidator validator = new StartupConfigValidator("", false, "", "mysql");
        assertThatThrownBy(() -> validator.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PLUGENTO_SECRET_KEY");
    }

    @Test
    @DisplayName("本地开发显式放行或已配置密钥时启动通过")
    void passesWhenAllowedOrConfigured() {
        assertThatCode(() -> new StartupConfigValidator("", true, "", "mysql").run(null)).doesNotThrowAnyException();
        assertThatCode(() -> new StartupConfigValidator("test-only-secret-key-0123456789", false, "", "mysql")
                .run(null)).doesNotThrowAnyException();
        assertThatCode(() -> new StartupConfigValidator("test-only-secret-key-0123456789", false, "", " Postgres ")
                .run(null)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("不支持的数据库方言启动即失败（ADR-0087）")
    void failsFastWhenDialectUnsupported() {
        assertThatThrownBy(() -> new StartupConfigValidator("test-only-secret-key-0123456789", false, "", "oracle")
                .run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PLUGENTO_DB_DIALECT");
    }

    @Test
    @DisplayName("部署拓扑提示：未配置 Redis 为单实例承诺，配置 Redis 仅部分共享且不承诺完整多实例")
    void topologyMessageReflectsClusterMode() {
        assertThat(StartupConfigValidator.topologyMessage("")).contains("单后端实例").contains("ADR-0072");
        assertThat(StartupConfigValidator.topologyMessage("redis://example.invalid:6379"))
                .contains("不承诺完整多实例部署").contains("ADR-0072");
        assertThatCode(() -> new StartupConfigValidator("test-only-secret-key-0123456789", false,
                "redis://example.invalid:6379", "mysql").run(null)).doesNotThrowAnyException();
    }
}
