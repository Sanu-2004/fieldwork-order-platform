package dev.orderflow.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CheckoutIT extends LivePlatform {
    @Test
    void quotesLivePricesAndReturnsIndividualAvailabilityProblems() throws Exception {
        var buyer = register();
        var available = product(2100, 3);
        var empty = product(4200, 0);
        String absentId = UUID.randomUUID().toString();
        var body = Map.of("items", List.of(
                Map.of("productId", available.path("id").asText(), "quantity", 2),
                Map.of("productId", empty.path("id").asText(), "quantity", 1),
                Map.of("productId", absentId, "quantity", 1)));

        post("/api/orders/quote", null, body, 401);
        var quote = post("/api/orders/quote", buyer.token(), body, 200);
        assertThat(quote.path("canCheckout").asBoolean()).isFalse();
        var items = quote.path("items");
        assertThat(items.get(0).path("unitPriceCents").asLong()).isEqualTo(2100);
        assertThat(items.get(0).path("available").asLong()).isEqualTo(3);
        assertThat(items.get(0).path("status").asText()).isEqualTo("AVAILABLE");
        assertThat(items.get(1).path("status").asText()).isEqualTo("INSUFFICIENT_STOCK");
        assertThat(items.get(2).path("status").asText()).isEqualTo("UNAVAILABLE");
        assertThat(get("/api/orders", buyer.token(), 200).path("totalElements").asLong()).isZero();
    }

    @Test
    void staleQuotedPriceRequiresReviewAndSuccessfulRetryRemainsIdempotent() throws Exception {
        var buyer = register();
        var product = product(2000, 5);
        String id = product.path("id").asText();
        String key = UUID.randomUUID().toString();
        var original = Map.of("items", List.of(Map.of("productId", id, "quantity", 2,
                "expectedUnitPriceCents", 2000)));
        var updated = Map.of("items", List.of(Map.of("productId", id, "quantity", 2,
                "expectedUnitPriceCents", 2500)));
        call("PUT", "/api/products/" + id, admin(), Map.of("name", product.path("name").asText(),
                "description", "New price", "unitPriceCents", 2500, "active", true), null).expect(200);

        call("POST", "/api/orders", buyer.token(), original, key).expect(409);
        assertThat(get("/api/orders", buyer.token(), 200).path("totalElements").asLong()).isZero();
        var order = call("POST", "/api/orders", buyer.token(), updated, key).expect(202);
        assertThat(order.path("totalCents").asLong()).isEqualTo(5000);
        assertThat(get("/api/orders/by-key/" + key, buyer.token(), 200).path("id")).isEqualTo(order.path("id"));
        get("/api/orders/by-key/" + key, register().token(), 404);

        call("PUT", "/api/products/" + id, admin(), Map.of("name", product.path("name").asText(),
                "description", "Another price", "unitPriceCents", 2600, "active", true), null).expect(200);
        assertThat(call("POST", "/api/orders", buyer.token(), updated, key).expect(202).path("id"))
                .isEqualTo(order.path("id"));
        String orderId = order.path("id").asText();
        orderState(buyer, orderId, "AWAITING_PAYMENT");
        pay(buyer, orderId, "DECLINE", 202);
        orderState(buyer, orderId, "CANCELLED");
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(stock(product)).isEqualTo(5));
    }
}
