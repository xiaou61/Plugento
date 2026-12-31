package io.github.xiaou61.plugento.web;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({WebProperties.class, OpenPlatformProperties.class, McpRegistryProperties.class})
public class WebConfiguration implements WebMvcConfigurer {

    private final WebProperties properties;
    private final AuditLogInterceptor auditLogInterceptor;

    public WebConfiguration(WebProperties properties, AuditLogInterceptor auditLogInterceptor) {
        this.properties = properties;
        this.auditLogInterceptor = auditLogInterceptor;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        // 服务端到服务端的公开回调可能携带调用方自己的 Origin，不能被管理端 CORS 白名单拦截；
        // 更具体的路径要先于 /api/** 注册。
        registry.addMapping("/api/v1/triggers/webhook/**")
                .allowedOriginPatterns("*")
                .allowedMethods("POST", "OPTIONS")
                .allowedHeaders("Content-Type", "Accept");
        registry.addMapping("/api/v1/channels/wecom/**")
                .allowedOriginPatterns("*")
                .allowedMethods("GET", "POST", "OPTIONS")
                .allowedHeaders("Content-Type", "Accept");
        registry.addMapping("/api/v1/internal/mcp-gateway/artifacts")
                .allowedOriginPatterns("*")
                .allowedMethods("POST", "OPTIONS")
                .allowedHeaders("Content-Type", "Accept", "Authorization");
        // 网页嵌入公开端点按嵌入应用 allowedOrigins 自行校验来源并回写 CORS 头（ADR-0085）
        registry.addMapping("/api/v1/public/embed/**")
                .allowedOriginPatterns("*")
                .allowedMethods("GET", "POST", "OPTIONS")
                .allowedHeaders("Content-Type", "Accept")
                .maxAge(3600);
        // AG-UI 兼容端点（ADR-0101）：第三方前端以 Authorization / X-API-Key 请求头接入，跨源预检放行
        registry.addMapping("/api/v1/ag-ui/**")
                .allowedOriginPatterns("*")
                .allowedMethods("POST", "GET", "OPTIONS")
                .allowedHeaders("Authorization", "Content-Type", "Accept", "X-API-Key")
                .maxAge(3600);
        registry.addMapping("/api/**")
                .allowedOrigins(properties.allowedOrigins().toArray(String[]::new))
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("Authorization", "Content-Type")
                .maxAge(3600);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(auditLogInterceptor).addPathPatterns("/api/v1/**");
    }
}
