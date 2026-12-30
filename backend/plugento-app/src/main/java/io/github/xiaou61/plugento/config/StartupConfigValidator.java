package io.github.xiaou61.plugento.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 启动配置校验（ADR-0066）：生产环境缺少 PLUGENTO_SECRET_KEY 时 fail-fast，
 * 避免服务看似启动成功、实际在首次加解密密钥时才报错；同时打印 0.0.1 部署拓扑提示（ADR-0072）。
 */
@Component
public class StartupConfigValidator implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StartupConfigValidator.class);

    private final String secretKey;
    private final boolean allowEmptySecretKey;
    private final String clusterRedisUrl;
    private final String dbDialect;

    public StartupConfigValidator(@Value("${plugento.security.secret-key:}") String secretKey,
            @Value("${plugento.security.allow-empty-secret-key:false}") boolean allowEmptySecretKey,
            @Value("${plugento.cluster.redis-url:}") String clusterRedisUrl,
            @Value("${plugento.db.dialect:mysql}") String dbDialect) {
        this.secretKey = secretKey == null ? "" : secretKey;
        this.allowEmptySecretKey = allowEmptySecretKey;
        this.clusterRedisUrl = clusterRedisUrl == null ? "" : clusterRedisUrl;
        this.dbDialect = dbDialect == null || dbDialect.isBlank() ? "mysql" : dbDialect.trim().toLowerCase();
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!"mysql".equals(dbDialect) && !"postgres".equals(dbDialect)) {
            throw new IllegalStateException(
                    "启动配置校验失败：不支持的 PLUGENTO_DB_DIALECT=" + dbDialect + "（可选：mysql、postgres，见 ADR-0087）");
        }
        log.info("数据库方言：{}（Flyway 目录 db/migration/{}，MyBatis databaseId={}）", dbDialect, dbDialect, dbDialect);
        if (clusterRedisUrl.isBlank()) {
            log.info(topologyMessage(clusterRedisUrl));
        } else {
            log.warn(topologyMessage(clusterRedisUrl));
        }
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

    /** 部署拓扑提示（ADR-0072）：0.0.1 为单后端实例承诺；配置 Redis 也只扩会话广播与会话锁。 */
    public static String topologyMessage(String clusterRedisUrl) {
        if (clusterRedisUrl == null || clusterRedisUrl.isBlank()) {
            return "部署拓扑：单后端实例模式（未配置 PLUGENTO_CLUSTER_REDIS_URL）；0.0.1 仅在单后端实例下保证会话锁、SSE 实时、限流、确认等待项等进程内状态一致（ADR-0072）";
        }
        return "已配置 PLUGENTO_CLUSTER_REDIS_URL：仅会话事件广播与会话锁跨实例共享；RunEventHub、限流、工具确认、"
                + "渠道澄清待选项、实时指标与定时线程仍为进程内状态，0.0.1 不承诺完整多实例部署（ADR-0072）";
    }
}
