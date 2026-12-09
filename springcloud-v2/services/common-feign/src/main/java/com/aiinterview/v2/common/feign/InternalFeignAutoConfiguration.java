package com.aiinterview.v2.common.feign;

import com.aiinterview.v2.common.security.SecurityHeaders;
import feign.RequestInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * 所有 Feign 调用自动携带内部令牌与链路 ID。
 */
@AutoConfiguration
@ConditionalOnClass(RequestInterceptor.class)
public class InternalFeignAutoConfiguration {

    private static final String DEFAULT_SECRET = "dev-only-secret-change-me-please";

    @Bean
    @ConditionalOnMissingBean
    public RequestInterceptor internalRequestInterceptor(
            @Value("${ai.security.internal-token:" + DEFAULT_SECRET + "}") String token) {
        return template -> {
            template.header(SecurityHeaders.INTERNAL_TOKEN, token);
            String traceId = org.slf4j.MDC.get("traceId");
            if (traceId != null && !traceId.isBlank()) {
                template.header(SecurityHeaders.REQUEST_ID, traceId);
            }
        };
    }
}
