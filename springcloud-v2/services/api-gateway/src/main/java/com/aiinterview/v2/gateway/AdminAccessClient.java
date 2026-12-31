package com.aiinterview.v2.gateway;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.SecurityHeaders;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;

@Component
public class AdminAccessClient {
    private final WebClient client;
    private final Duration timeout;

    public AdminAccessClient(@Qualifier("discoveryWebClientBuilder") WebClient.Builder builder,
                             @Value("${ai.security.internal-token}") String internalToken,
                             @Value("${ai.security.admin-access-timeout:8s}") Duration timeout) {
        this.client = builder.baseUrl("http://admin-service")
                .defaultHeader(SecurityHeaders.INTERNAL_TOKEN, internalToken).build();
        this.timeout = timeout;
    }

    public record Access(boolean superAdmin, List<String> permissions) {}

    public Mono<Access> resolve(String userId) {
        return client.get().uri("/internal/admin/access/{id}", userId).retrieve()
                .bodyToMono(new ParameterizedTypeReference<ApiResponse<Access>>() {})
                .filter(result -> result.success() && result.data() != null && result.data().permissions() != null)
                .map(ApiResponse::data)
                .switchIfEmpty(Mono.error(new IllegalStateException("No authorization result")))
                .timeout(timeout);
    }
}
