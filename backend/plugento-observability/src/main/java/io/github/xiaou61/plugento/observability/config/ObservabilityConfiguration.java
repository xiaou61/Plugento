package io.github.xiaou61.plugento.observability.config;

import io.github.xiaou61.plugento.kernel.api.module.ModuleDescriptor;
import io.github.xiaou61.plugento.kernel.api.module.PlatformModule;
import java.util.List;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 运行监控与可观测可选模块装配：Bean 常驻，是否对外启用由平台设置 features.observability 在运行时控制。 */
@Configuration(proxyBeanMethods = false)
@MapperScan({"io.github.xiaou61.plugento.observability.anomaly", "io.github.xiaou61.plugento.observability.performance"})
public class ObservabilityConfiguration {

    @Bean
    PlatformModule observabilityPlatformModule() {
        return () -> new ModuleDescriptor("observability", "运行监控与可观测",
                "运行追踪、OTLP 接入、实时指标聚合与监控大盘（默认开启，可关闭）",
                List.of("observability"), List.of("observability"), List.of(), "features.observability");
    }
}
