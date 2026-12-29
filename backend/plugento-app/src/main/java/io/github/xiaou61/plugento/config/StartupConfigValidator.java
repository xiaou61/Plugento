package io.github.xiaou61.plugento.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 启动配置校验（ADR-0066）：生产环境缺少 PLUGENTO_SECRET_KEY 时 fail-fast，
 * 避免服务看似启动成功、实际在首次加解密密钥时才报错。
 */
@Component
public class StartupConfigValidator implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StartupConfigValidator.class);

    private final String secretKey;
    private final boolean allowEmptySecretKey;

    public StartupConfigValidator(@Value("${plugento.security.secret-key:}") String secretKey,
            @Value("${plugento.security.allow-empty-secret-key:false}") boolean allowEmptySecretKey) {
        this.secretKey = secretKey == null ? "" : secretKey;
        this.allowEmptySecretKey = allowEmptySecretKey;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (secretKey.isBlank()) {
            if (!allowEmptySecretKey) {
                throw new IllegalStateException(
                        "启动配置校验失败：未配置 PLUGENTO_SECRET_KEY（本地开发可设置 plugento.security.allow-empty-secret-key=true）");
            }
            log.warn("未配置 PLUGENTO_SECRET_KEY，已按 allow-empty-secret-key=true 放行（仅限本地开发）");
            return;
        }
        if (secretKey.trim().length() < 16) {
            log.warn("PLUGENTO_SECRET_KEY 长度较短（{} 字符），建议使用至少 32 字符随机密钥", secretKey.trim().length());
        }
    }
}
