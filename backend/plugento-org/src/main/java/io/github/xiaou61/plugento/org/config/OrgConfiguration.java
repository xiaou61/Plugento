package io.github.xiaou61.plugento.org.config;

import io.github.xiaou61.plugento.kernel.api.module.ModuleDescriptor;
import io.github.xiaou61.plugento.kernel.api.module.PlatformModule;
import java.util.List;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 组织治理可选模块装配：Bean 常驻，是否对外启用由平台设置 features.org 在运行时控制。 */
@Configuration(proxyBeanMethods = false)
@MapperScan("io.github.xiaou61.plugento.org.persistence")
public class OrgConfiguration {

    @Bean
    PlatformModule orgPlatformModule() {
        return () -> new ModuleDescriptor("org", "组织治理与 SCIM",
                "组织单元、SCIM 2.0 入站目录同步（Users/Groups）与组织级策略模板（默认关闭）",
                List.of("org"), List.of("org"), List.of(), "features.org");
    }
}
