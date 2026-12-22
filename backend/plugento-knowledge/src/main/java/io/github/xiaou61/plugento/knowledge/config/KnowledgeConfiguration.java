package io.github.xiaou61.plugento.knowledge.config;

import io.github.xiaou61.plugento.kernel.api.module.ModuleDescriptor;
import io.github.xiaou61.plugento.kernel.api.module.PlatformModule;
import java.util.List;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 知识库可选模块装配：仅 plugento.knowledge.enabled=true 时注册 Mapper、服务与上下文增强。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "plugento.knowledge", name = "enabled", havingValue = "true")
@MapperScan("io.github.xiaou61.plugento.knowledge.persistence")
public class KnowledgeConfiguration {

    @Bean
    PlatformModule knowledgePlatformModule() {
        return () -> new ModuleDescriptor("knowledge", "知识库",
                "企业知识库：文档解析分块、关键词/向量混合检索、上下文注入与引用来源",
                List.of("knowledge"), List.of("knowledge"), List.of());
    }
}
