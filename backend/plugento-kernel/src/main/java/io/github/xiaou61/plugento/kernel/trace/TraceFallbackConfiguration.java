package io.github.xiaou61.plugento.kernel.trace;

import io.github.xiaou61.plugento.kernel.api.trace.TraceRecorder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 未装配可观测模块（plugento-observability）时的内核兜底：TraceRecorder 退化为空实现。 */
@Configuration(proxyBeanMethods = false)
public class TraceFallbackConfiguration {

    @Bean
    @ConditionalOnMissingBean(TraceRecorder.class)
    TraceRecorder noopTraceRecorder() {
        return new NoopTraceRecorder();
    }
}
