package com.aiinterview.v2.gateway;

import com.aiinterview.v2.common.security.GatewaySignature;
import com.aiinterview.v2.common.security.JwtClaims;
import com.aiinterview.v2.common.security.JwtService;
import com.aiinterview.v2.common.security.JwtVerificationException;
import com.aiinterview.v2.common.security.SecurityHeaders;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * 在网关统一校验 JWT，并把经过签名的身份头传给下游服务。
 */
@Component
public class JwtAuthFilter implements GlobalFilter, Ordered {

    private static final Set<String> PUBLIC_PATHS = Set.of(
            "/api/v2/auth/register",
            "/api/v2/auth/login"
    );
    private static final List<String> PUBLIC_PREFIXES = List.of(
            "/actuator/",
            "/api/v2/payments/callbacks/"
    );

    private final JwtService jwtService;
    private final GatewaySignature gatewaySignature;

    public JwtAuthFilter(JwtService jwtService, GatewaySignature gatewaySignature) {
        this.jwtService = jwtService;
        this.gatewaySignature = gatewaySignature;
    }

    @Override
    public int getOrder() {
        return -100;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        if (HttpMethod.OPTIONS.equals(request.getMethod())) {
            return chain.filter(stripIdentity(exchange));
        }
        if (isPublic(request.getPath().value())) {
            return chain.filter(stripIdentity(exchange));
        }

        JwtClaims claims;
        try {
            claims = jwtService.verify(extractToken(request));
        } catch (JwtVerificationException e) {
            return reject(exchange, HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", e.getMessage());
        }

        String role = claims.role() == null || claims.role().isBlank() ? "USER" : claims.role();
        if (request.getPath().value().startsWith("/api/v2/admin") && !"ADMIN".equalsIgnoreCase(role)) {
            return reject(exchange, HttpStatus.FORBIDDEN, "FORBIDDEN", "需要管理员权限");
        }

        long timestamp = Instant.now().getEpochSecond();
        String signature = gatewaySignature.sign(claims.userId(), role, timestamp);
        ServerHttpRequest authenticated = stripIdentity(exchange).getRequest().mutate()
                .headers(headers -> {
                    headers.set(SecurityHeaders.USER_ID, claims.userId());
                    headers.set(SecurityHeaders.USER_ROLE, role);
                    headers.set(SecurityHeaders.USER_TIMESTAMP, Long.toString(timestamp));
                    headers.set(SecurityHeaders.USER_SIGNATURE, signature);
                })
                .build();
        return chain.filter(exchange.mutate().request(authenticated).build());
    }

    private ServerWebExchange stripIdentity(ServerWebExchange exchange) {
        ServerHttpRequest cleaned = exchange.getRequest().mutate()
                .headers(headers -> {
                    headers.remove(SecurityHeaders.USER_ID);
                    headers.remove(SecurityHeaders.USER_ROLE);
                    headers.remove(SecurityHeaders.USER_TIMESTAMP);
                    headers.remove(SecurityHeaders.USER_SIGNATURE);
                })
                .build();
        return exchange.mutate().request(cleaned).build();
    }

    private boolean isPublic(String path) {
        return PUBLIC_PATHS.contains(path) || PUBLIC_PREFIXES.stream().anyMatch(path::startsWith);
    }

    private String extractToken(ServerHttpRequest request) {
        String authorization = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (authorization != null && authorization.startsWith("Bearer ")) {
            return authorization.substring(7);
        }
        return request.getQueryParams().getFirst("token");
    }

    private Mono<Void> reject(ServerWebExchange exchange, HttpStatus status, String code, String message) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        String body = "{\"success\":false,\"data\":null,\"error\":{\"code\":\"" + code + "\",\"message\":\"" + message + "\"}}";
        DataBuffer buffer = response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8));
        return response.writeWith(Mono.just(buffer));
    }
}
