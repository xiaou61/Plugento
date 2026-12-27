package io.github.xiaou61.plugento.workflow.config;

import io.github.xiaou61.plugento.kernel.api.module.ModuleDescriptor;
import io.github.xiaou61.plugento.kernel.api.module.PlatformModule;
import java.util.List;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 多 Agent 工作流编排可选模块装配：Bean 常驻，是否对外启用由平台设置 features.workflow 在运行时控制。 */
@Configuration(proxyBeanMethods = false)
@MapperScan("io.github.xiaou61.plugento.workflow.persistence")
public class WorkflowConfiguration {

    @Bean
    PlatformModule workflowPlatformModule() {
        return () -> new ModuleDescriptor("workflow", "工作流编排",
                "多 Agent 工作流编排：固定步骤串行（Agent 步骤 + 人工审批节点），每步复用会话、Run、确认与审计（默认关闭）",
                List.of("workflow"), List.of("workflow"), List.of(), "features.workflow");
    }
}
