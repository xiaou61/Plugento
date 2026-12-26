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
                "意图与澄清：NATIVE Run 内置只读工具 ask_user_question 与澄清指引，可选 LLM 影子信号仅写 Trace（默认关闭）",
                List.of("intent"), List.of(), List.of(), "features.intent");
    }
}
