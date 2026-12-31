package io.github.xiaou61.plugento.a2a.config;

import io.github.xiaou61.plugento.a2a.application.A2aCardSignatureService;
import io.github.xiaou61.plugento.kernel.api.module.ModuleDescriptor;
import io.github.xiaou61.plugento.kernel.api.module.PlatformModule;
import java.util.List;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * A2A 互操作可选模块装配：Bean 常驻，是否对外启用由平台设置 features.a2a 在运行时控制（默认关闭，ADR-0099）。
 */
@Configuration(proxyBeanMethods = false)
@MapperScan("io.github.xiaou61.plugento.a2a.persistence")
@EnableConfigurationProperties(A2aProperties.class)
public class A2aConfiguration {

    @Bean
    A2aCardSignatureService a2aCardSignatureService(A2aProperties properties) {
        return new A2aCardSignatureService(properties.agentCardSigningKey());
    }

    @Bean
    PlatformModule a2aPlatformModule() {
        return () -> new ModuleDescriptor("a2a", "A2A 互操作",
                "A2A v1.0 双向互操作：出站 Agent Card 与 SendMessage/Task/Artifact 协议服务端，入站远程 A2A Agent 登记与工作流 A2A 步骤（默认关闭）",
                List.of("a2a"), List.of("a2a"), List.of(), "features.a2a");
    }
}
