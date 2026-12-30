package io.github.xiaou61.plugento.config;

import java.util.Properties;
import javax.sql.DataSource;
import org.apache.ibatis.mapping.DatabaseIdProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis 方言选择（ADR-0063 / ADR-0087）：databaseId 直接取自 {@code PLUGENTO_DB_DIALECT}（plugento.db.dialect），
 * 不按 JDBC 元数据 productName 猜测（信创库驱动 productName 不统一）。
 */
@Configuration(proxyBeanMethods = false)
public class DatabaseDialectConfiguration {

    @Bean
    DatabaseIdProvider databaseIdProvider(@Value("${plugento.db.dialect:mysql}") String dialect) {
        String normalized = dialect == null || dialect.isBlank() ? "mysql" : dialect.trim().toLowerCase();
        return new DatabaseIdProvider() {
            @Override
            public String getDatabaseId(DataSource dataSource) {
                return normalized;
            }

            @Override
            public void setProperties(Properties p) {
                // 方言由 plugento.db.dialect 显式指定，不使用额外 provider 属性
            }
        };
    }
}
