package io.github.xiaou61.plugento.eval.config;

import io.github.xiaou61.plugento.kernel.api.module.ModuleDescriptor;
import io.github.xiaou61.plugento.kernel.api.module.PlatformModule;
import java.util.List;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Agent 评测中心可选模块装配：Bean 常驻，是否对外启用由平台设置 features.eval 在运行时控制。 */
@Configuration(proxyBeanMethods = false)
@MapperScan("io.github.xiaou61.plugento.eval.persistence")
public class EvalConfiguration {

    @Bean
    PlatformModule evalPlatformModule() {
        return () -> new ModuleDescriptor("eval", "Agent 评测中心",
                "Agent 评测集、用例回归执行与通过率统计（默认关闭）",
                List.of("eval"), List.of("eval"), List.of(), "features.eval");
    }
}
