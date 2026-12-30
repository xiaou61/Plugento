package io.github.xiaou61.plugento.web;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** 开放平台配置（前缀 plugento.open-platform）：应用包签名密钥等可选配置。 */
@ConfigurationProperties(prefix = "plugento.open-platform")
public record OpenPlatformProperties(String appPackageSigningKey) {

    public OpenPlatformProperties {
        appPackageSigningKey = appPackageSigningKey == null ? "" : appPackageSigningKey.trim();
    }

    /** 是否配置了应用包签名密钥；未配置时导出的应用包不带签名、导入不校验签名。 */
    public boolean signingConfigured() {
        return !appPackageSigningKey.isEmpty();
    }
}
