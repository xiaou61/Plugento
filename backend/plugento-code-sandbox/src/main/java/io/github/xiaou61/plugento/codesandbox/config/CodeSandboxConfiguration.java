package io.github.xiaou61.plugento.codesandbox.config;

import io.github.xiaou61.plugento.kernel.api.module.ModuleDescriptor;
import io.github.xiaou61.plugento.kernel.api.module.PlatformModule;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 代码执行可选模块装配：Bean 常驻，是否对外启用由平台设置 features.code-sandbox 在运行时控制。 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CodeSandboxProperties.class)
public class CodeSandboxConfiguration {

    @Bean
    PlatformModule codeSandboxPlatformModule() {
        return () -> new ModuleDescriptor("code-sandbox", "代码执行",
                "自建 Agent 代码执行沙箱：在隔离的 Python 容器内执行模型生成的代码（按 Run 隔离，默认关闭）",
                List.of("code-sandbox"), List.of(), List.of(), "features.code-sandbox");
    }
}
