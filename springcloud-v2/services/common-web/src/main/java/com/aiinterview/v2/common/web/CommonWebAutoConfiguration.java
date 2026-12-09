package com.aiinterview.v2.common.web;

import com.aiinterview.v2.common.security.GatewaySignature;
import com.aiinterview.v2.common.security.JwtService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;

import java.time.Duration;

/**
 * 业务服务引入 common-web 后自动获得链路 ID、身份验签与统一异常处理。
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class CommonWebAutoConfiguration {

    private static final String DEFAULT_SECRET = "dev-only-secret-change-me-please";

    @Bean
    @ConditionalOnMissingBean
    public JwtService jwtService(@Value("${ai.security.jwt-secret:" + DEFAULT_SECRET + "}") String secret,
                                 @Value("${ai.security.jwt-ttl:12h}") Duration ttl) {
        return new JwtService(secret, ttl);
    }

    @Bean
    @ConditionalOnMissingBean
    public GatewaySignature gatewaySignature(@Value("${ai.security.gateway-secret:" + DEFAULT_SECRET + "}") String secret) {
        return new GatewaySignature(secret, Duration.ofMinutes(5));
    }

    @Bean
    public FilterRegistrationBean<TraceIdFilter> traceIdFilter() {
        FilterRegistrationBean<TraceIdFilter> registration = new FilterRegistrationBean<>(new TraceIdFilter());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    @Bean
    public FilterRegistrationBean<IdentityFilter> identityFilter(GatewaySignature gatewaySignature) {
        FilterRegistrationBean<IdentityFilter> registration = new FilterRegistrationBean<>(new IdentityFilter(gatewaySignature));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        return registration;
    }

    @Bean
    public FilterRegistrationBean<InternalAuthFilter> internalAuthFilter(
            @Value("${ai.security.internal-token:" + DEFAULT_SECRET + "}") String token) {
        FilterRegistrationBean<InternalAuthFilter> registration = new FilterRegistrationBean<>(new InternalAuthFilter(token));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 5);
        return registration;
    }

    @Bean
    @ConditionalOnMissingBean
    public GlobalExceptionHandler globalExceptionHandler() {
        return new GlobalExceptionHandler();
    }
}
