package dev.orderflow.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class GatewayIT extends LivePlatform {
    @Test
    void routesPublicProtectedAndInternalRequests() throws Exception {
        assertThat(get("/api/products?size=2", null, 200).path("content").isArray()).isTrue();
        get("/api/orders", null, 401);
        get("/api/orders", "malformed-token", 401);

        var customer = register();
        get("/api/orders", customer.token(), 200);
        get("/api/payments/00000000-0000-4000-8000-000000000000", customer.token(), 404);
        get("/api/notifications", customer.token(), 200);
        post("/internal/catalog/quote", customer.token(), Map.of("productIds", java.util.List.of()), 403);
    }
}
