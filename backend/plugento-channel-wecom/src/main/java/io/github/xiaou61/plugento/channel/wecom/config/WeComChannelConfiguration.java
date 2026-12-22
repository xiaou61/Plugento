package io.github.xiaou61.plugento.channel.wecom.config;

import io.github.xiaou61.plugento.kernel.api.module.ModuleDescriptor;
import io.github.xiaou61.plugento.kernel.api.module.PlatformModule;
import java.util.List;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 企业微信渠道可选模块装配：仅 plugento.wecom-channel.enabled=true 时注册 Mapper 与服务。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "plugento.wecom-channel", name = "enabled", havingValue = "true")
@MapperScan("io.github.xiaou61.plugento.channel.wecom.persistence")
public class WeComChannelConfiguration {

    @Bean
    PlatformModule weComChannelPlatformModule() {
        return () -> new ModuleDescriptor("wecom-channel", "企业微信渠道",
                "企业微信双向消息与互动卡片确认（消息触发 Run、确认卡片、超时/越权/幂等）",
                List.of("wecom-channel"), List.of("access"), List.of());
    }
}
