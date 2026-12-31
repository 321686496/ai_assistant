package com.aiinterview.v2.gateway;

import com.aiinterview.v2.common.security.GatewaySignature;
import com.aiinterview.v2.common.security.JwtClaims;
import com.aiinterview.v2.common.security.JwtService;
import com.aiinterview.v2.common.security.JwtVerificationException;
import com.aiinterview.v2.common.security.SecurityHeaders;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    private static final Logger log = LoggerFactory.getLogger(JwtAuthFilter.class);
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
    private final AdminAccessClient adminAccess;

    public JwtAuthFilter(JwtService jwtService, GatewaySignature gatewaySignature, AdminAccessClient adminAccess) {
        this.jwtService = jwtService;
        this.gatewaySignature = gatewaySignature;
        this.adminAccess = adminAccess;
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

        if (!requiresAdminAccess(request)) {
            return forward(exchange, chain, claims.userId(), "USER", "");
        }
        return adminAccess.resolve(claims.userId())
                .map(java.util.Optional::of)
                .doOnError(error -> log.warn("后台权限查询失败，userId={}，原因：{}", claims.userId(), error.toString()))
                .onErrorReturn(java.util.Optional.empty())
                .defaultIfEmpty(java.util.Optional.empty())
                .flatMap(result -> {
                    if (result.isEmpty()) return reject(exchange, HttpStatus.SERVICE_UNAVAILABLE,
                            "ADMIN_ACCESS_UNAVAILABLE", "后台权限服务暂时不可用，请稍后重试");
                    var access = result.get();
                    if (!access.superAdmin() && access.permissions().isEmpty()) {
                        return reject(exchange, HttpStatus.FORBIDDEN, "FORBIDDEN", "没有后台访问权限");
                    }
                    String role = access.superAdmin() ? "ADMIN" : "USER";
                    String permissions = access.superAdmin() ? "" : String.join(",", access.permissions());
                    return forward(exchange, chain, claims.userId(), role, permissions);
                });
    }

    private Mono<Void> forward(ServerWebExchange exchange, GatewayFilterChain chain,
                               String userId, String role, String permissions) {
        long timestamp = Instant.now().getEpochSecond();
        String signature = gatewaySignature.sign(userId, role, timestamp, permissions);
        ServerHttpRequest authenticated = stripIdentity(exchange).getRequest().mutate()
                .headers(headers -> {
                    headers.set(SecurityHeaders.USER_ID, userId);
                    headers.set(SecurityHeaders.USER_ROLE, role);
                    if (!permissions.isEmpty()) headers.set(SecurityHeaders.USER_PERMISSIONS, permissions);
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
                    headers.remove(SecurityHeaders.USER_PERMISSIONS);
                    headers.remove(SecurityHeaders.INTERNAL_TOKEN);
                })
                .build();
        return exchange.mutate().request(cleaned).build();
    }

    private static final List<org.springframework.web.util.pattern.PathPattern> ADMIN_PATHS = patterns(
            "/api/v2/admin/**", "/api/v2/ai/config-groups/**", "/api/v2/ai/tools/**", "/api/v2/knowledge/admin/**");
    private static final List<org.springframework.web.util.pattern.PathPattern> USER_QUESTION_PATHS = patterns(
            "/api/v2/questions/recommend", "/api/v2/questions/ai-generate", "/api/v2/questions/practice-sessions/**",
            "/api/v2/questions/practice-records/**", "/api/v2/questions/practice/**");
    private static final org.springframework.web.util.pattern.PathPattern SELF_ACCESS = pattern("/api/v2/admin/rbac/me");
    private static final org.springframework.web.util.pattern.PathPattern WIKI = pattern("/api/v2/knowledge/wiki/**");
    private static final org.springframework.web.util.pattern.PathPattern WIKI_SEARCH = pattern("/api/v2/knowledge/wiki/search");
    private static final org.springframework.web.util.pattern.PathPattern QUESTIONS = pattern("/api/v2/questions/**");

    private static org.springframework.web.util.pattern.PathPattern pattern(String value) {
        return org.springframework.web.util.pattern.PathPatternParser.defaultInstance.parse(value);
    }

    static boolean requiresAdminAccess(ServerHttpRequest request) {
        var path = request.getPath().pathWithinApplication();
        if (SELF_ACCESS.matches(path) && HttpMethod.GET.equals(request.getMethod())) return false;
        if (ADMIN_PATHS.stream().anyMatch(pattern -> pattern.matches(path))) return true;
        if (WIKI.matches(path) && !HttpMethod.GET.equals(request.getMethod()) && !HttpMethod.HEAD.equals(request.getMethod())
                && !(WIKI_SEARCH.matches(path) && HttpMethod.POST.equals(request.getMethod()))) return true;
        return QUESTIONS.matches(path) && USER_QUESTION_PATHS.stream().noneMatch(pattern -> pattern.matches(path));
    }

    private static List<org.springframework.web.util.pattern.PathPattern> patterns(String... values) {
        return java.util.Arrays.stream(values).map(org.springframework.web.util.pattern.PathPatternParser.defaultInstance::parse).toList();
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
