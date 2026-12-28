package io.github.xiaou61.plugento.channel.im.config;

import io.github.xiaou61.plugento.kernel.api.module.ModuleDescriptor;
import io.github.xiaou61.plugento.kernel.api.module.PlatformModule;
import java.util.List;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 钉钉 / 飞书 IM 渠道可选模块装配：Bean 常驻，是否对外启用由平台设置 features.im-channel 在运行时控制。 */
@Configuration(proxyBeanMethods = false)
@MapperScan("io.github.xiaou61.plugento.channel.im.persistence")
public class ImChannelConfiguration {

    @Bean
    PlatformModule imChannelPlatformModule() {
        return () -> new ModuleDescriptor("im-channel", "钉钉/飞书渠道",
                "钉钉与飞书机器人双向消息：回调验签/解密、消息触发 Run、文本确认与澄清编号问答（默认关闭）",
                List.of("im-channel"), List.of("access"), List.of(), "features.im-channel");
    }
}
