package com.aiinterview.v2.gateway;

import com.aiinterview.v2.common.security.GatewaySignature;
import com.aiinterview.v2.common.security.JwtService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.loadbalancer.LoadBalanced;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
public class GatewaySecurityConfig {

    @Bean
    @LoadBalanced
    public WebClient.Builder discoveryWebClientBuilder() {
        return WebClient.builder();
    }

    @Bean
    public JwtService jwtService(@Value("${ai.security.jwt-secret}") String secret,
                                 @Value("${ai.security.jwt-ttl:12h}") Duration ttl) {
        return new JwtService(secret, ttl);
    }

    @Bean
    public GatewaySignature gatewaySignature(@Value("${ai.security.gateway-secret}") String secret) {
        return new GatewaySignature(secret, Duration.ofMinutes(5));
    }
}
