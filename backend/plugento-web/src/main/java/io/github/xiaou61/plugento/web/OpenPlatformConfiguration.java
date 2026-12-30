package io.github.xiaou61.plugento.web;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;

/** 开放平台持久化 Mapper 扫描（OAuth 客户端/令牌、API Key、嵌入应用与访客会话）。 */
@Configuration(proxyBeanMethods = false)
@MapperScan("io.github.xiaou61.plugento.web.persistence")
public class OpenPlatformConfiguration {
}
