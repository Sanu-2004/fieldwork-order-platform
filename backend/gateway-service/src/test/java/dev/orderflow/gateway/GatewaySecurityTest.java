package dev.orderflow.gateway;

import dev.orderflow.common.security.JwtSettings;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.WebFilterChainProxy;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerResponse;

class GatewaySecurityTest {
    private final JwtSettings jwt = new JwtSettings("gateway-test",
            Base64.getEncoder().encodeToString(new byte[32]));
    private final WebTestClient client = WebTestClient.bindToRouterFunction(RouterFunctions.route()
            .GET("/api/products", request -> ServerResponse.ok().build())
            .POST("/api/auth/login", request -> ServerResponse.ok().build())
            .GET("/api/orders", request -> ServerResponse.ok().build())
            .POST("/internal/catalog/quote", request -> ServerResponse.ok().build())
            .build())
            .webFilter(new WebFilterChainProxy(List.of(
                    new GatewaySecurity().gatewaySecurityFilter(ServerHttpSecurity.http(), jwt))))
            .build();

    @Test
    void anonymousClientsCanBrowseAndLogin() {
        client.get().uri("/api/products").exchange().expectStatus().isOk();
        client.post().uri("/api/auth/login").exchange().expectStatus().isOk();
    }

    @Test
    void ordersRequireAValidToken() {
        client.get().uri("/api/orders").exchange().expectStatus().isUnauthorized();
        client.get().uri("/api/orders").headers(headers -> headers.setBearerAuth("invalid"))
                .exchange().expectStatus().isUnauthorized();
        client.get().uri("/api/orders").headers(headers -> headers.setBearerAuth(token()))
                .exchange().expectStatus().isOk();
    }

    @Test
    void authenticatedClientsCannotUseInternalRoutes() {
        client.post().uri("/internal/catalog/quote").headers(headers -> headers.setBearerAuth(token()))
                .exchange().expectStatus().isForbidden();
    }

    private String token() {
        return jwt.issue(UUID.randomUUID(), "CUSTOMER").getTokenValue();
    }
}
