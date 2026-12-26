package io.github.xiaou61.plugento.intent;

import io.github.xiaou61.plugento.kernel.api.module.ModuleDescriptor;
import io.github.xiaou61.plugento.kernel.api.module.PlatformModule;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 意图与澄清可选模块装配：Bean 常驻，是否对外启用由平台设置 features.intent 在运行时控制。 */
@Configuration(proxyBeanMethods = false)
public class IntentConfiguration {

    @Bean
    PlatformModule intentPlatformModule() {
        return () -> new ModuleDescriptor("intent", "意图与澄清",
                "意图与澄清信号：NATIVE Run 用默认模型识别任务意图与歧义并写 Trace，可选软澄清提示（默认关闭）",
                List.of("intent"), List.of(), List.of(), "features.intent");
    }
}
