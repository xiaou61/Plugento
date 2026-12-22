package io.github.xiaou61.plugento.knowledge.config;

import io.github.xiaou61.plugento.kernel.api.module.ModuleDescriptor;
import io.github.xiaou61.plugento.kernel.api.module.PlatformModule;
import io.github.xiaou61.plugento.knowledge.KnowledgeService;
import java.util.List;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 知识库可选模块装配：Bean 常驻，是否对外启用由平台设置 features.knowledge 在运行时控制。 */
@Configuration(proxyBeanMethods = false)
@MapperScan("io.github.xiaou61.plugento.knowledge.persistence")
public class KnowledgeConfiguration {

    @Bean
    PlatformModule knowledgePlatformModule() {
        return () -> new ModuleDescriptor("knowledge", "知识库",
                "企业知识库：文档解析分块、关键词/向量混合检索、上下文注入与引用来源（含长期记忆与会话纪要）",
                List.of("knowledge"), List.of("knowledge"), List.of(), "features.knowledge");
    }

    @Bean
    ApplicationRunner knowledgeIndexRecovery(KnowledgeService knowledgeService) {
        return args -> knowledgeService.recoverUnfinishedIndexes();
    }
}
