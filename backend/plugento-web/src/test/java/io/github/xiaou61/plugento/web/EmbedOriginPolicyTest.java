package io.github.xiaou61.plugento.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EmbedOriginPolicyTest {

    @Test
    @DisplayName("来源白名单规范化：去重小写、拒绝路径/通配/非 http(s)")
    void normalizeOrigins() {
        List<String> origins = EmbedOriginPolicy.normalizeOrigins(
                List.of("https://Example.com/", "http://localhost:5173", "https://example.com", " "));
        assertThat(origins).containsExactly("https://example.com", "http://localhost:5173");
        assertThatThrownBy(() -> EmbedOriginPolicy.normalizeOrigins(List.of("https://example.com/path")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EmbedOriginPolicy.normalizeOrigins(List.of("*")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EmbedOriginPolicy.normalizeOrigins(List.of("ftp://example.com")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("同源与白名单判定：白名单为空仅同源；外部来源按精确 Origin 匹配")
    void isAllowed() {
        assertThat(EmbedOriginPolicy.isAllowed("http://127.0.0.1:8080", List.of(), "127.0.0.1:8080")).isTrue();
        assertThat(EmbedOriginPolicy.isAllowed("https://evil.example.com", List.of(), "127.0.0.1:8080")).isFalse();
        assertThat(EmbedOriginPolicy.isAllowed("https://allowed.example.com",
                List.of("https://allowed.example.com"), "127.0.0.1:8080")).isTrue();
        assertThat(EmbedOriginPolicy.isAllowed("https://sub.allowed.example.com",
                List.of("https://allowed.example.com"), "127.0.0.1:8080")).isFalse();
        assertThat(EmbedOriginPolicy.isAllowed("https://ALLOWED.example.com",
                List.of("https://allowed.example.com"), "127.0.0.1:8080")).isTrue();
        assertThat(EmbedOriginPolicy.isAllowed("null", List.of(), "127.0.0.1:8080")).isFalse();
    }

    @Test
    @DisplayName("Referer 取来源")
    void originOfUrl() {
        assertThat(EmbedOriginPolicy.originOfUrl("https://site.example.com/page/1?x=1"))
                .isEqualTo("https://site.example.com");
        assertThat(EmbedOriginPolicy.originOfUrl("http://localhost:3000/")).isEqualTo("http://localhost:3000");
        assertThat(EmbedOriginPolicy.originOfUrl("not a url")).isNull();
    }
}
