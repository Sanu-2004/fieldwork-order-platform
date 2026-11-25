package dev.orderflow.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class OrderIT extends LivePlatform {
    @Test
    void concurrentRequestsWithTheSameKeyCreateOneOrderAndOneReservation() throws Exception {
        var customer = register();
        var product = product(2300, 5);
        String key = UUID.randomUUID().toString();

        try (ExecutorService threads = Executors.newFixedThreadPool(2)) {
            var first = threads.submit(() -> order(customer, product, 2, key));
            var second = threads.submit(() -> order(customer, product, 2, key));
            var a = first.get(15, TimeUnit.SECONDS);
            var b = second.get(15, TimeUnit.SECONDS);
            String id = a.path("id").asText();
            assertThat(b.path("id").asText()).isEqualTo(id);
            assertThat(orderState(customer, id, "AWAITING_PAYMENT").path("totalCents").asLong()).isEqualTo(4600);
            assertThat(stock(product)).isEqualTo(3);
            assertThat(get("/api/orders?size=1", customer.token(), 200).path("totalElements").asLong()).isEqualTo(1);

            call("POST", "/api/orders", customer.token(), Map.of("items", List.of(Map.of("productId",
                    product.path("id").asText(), "quantity", 1))), key).expect(409);
            get("/api/orders/" + id, register().token(), 404);
            pay(customer, id, "DECLINE", 202);
            orderState(customer, id, "CANCELLED");
        }
    }

    @Test
    void distinctOrdersCannotOversellTheLastUnit() throws Exception {
        var customer = register();
        var product = product(2300, 1);
        try (ExecutorService threads = Executors.newFixedThreadPool(2)) {
            var first = threads.submit(() -> order(customer, product, 1, UUID.randomUUID().toString()));
            var second = threads.submit(() -> order(customer, product, 1, UUID.randomUUID().toString()));
            var ids = List.of(first.get(15, TimeUnit.SECONDS).path("id").asText(),
                    second.get(15, TimeUnit.SECONDS).path("id").asText());
            await().atMost(Duration.ofSeconds(25)).untilAsserted(() ->
                    assertThat(states(customer, ids).stream().map(row -> row.path("status").asText()))
                            .containsExactlyInAnyOrder("AWAITING_PAYMENT", "CANCELLED"));
            assertThat(stock(product)).isZero();
            var states = states(customer, ids);
            String reserved = states.stream().filter(row -> "AWAITING_PAYMENT".equals(row.path("status").asText()))
                    .findFirst().orElseThrow().path("id").asText();
            assertThat(states.stream().anyMatch(row -> "INSUFFICIENT_STOCK".equals(row.path("reason").asText()))).isTrue();
            pay(customer, reserved, "DECLINE", 202);
            orderState(customer, reserved, "CANCELLED");
        }
    }

    private List<JsonNode> states(Customer customer, List<String> ids) throws Exception {
        return List.of(get("/api/orders/" + ids.get(0), customer.token(), 200),
                get("/api/orders/" + ids.get(1), customer.token(), 200));
    }
}
