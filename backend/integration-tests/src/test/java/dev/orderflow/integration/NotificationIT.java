package dev.orderflow.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NotificationIT extends LivePlatform {
    @Test
    void terminalNotificationIsPrivateAndMarkingReadIsIdempotent() throws Exception {
        var customer = register();
        var product = product(1900, 1);
        String id = order(customer, product, 1, UUID.randomUUID().toString()).path("id").asText();
        orderState(customer, id, "AWAITING_PAYMENT");
        pay(customer, id, "APPROVE", 202);
        orderState(customer, id, "CONFIRMED");
        await().atMost(Duration.ofSeconds(25)).untilAsserted(
                () -> assertThat(inbox(customer).path("totalElements").asLong()).isEqualTo(1));

        var notification = inbox(customer).path("content").get(0);
        assertThat(notification.path("orderId").asText()).isEqualTo(id);
        assertThat(notification.path("type").asText()).isEqualTo("ORDER_CONFIRMED");
        assertThat(notification.path("readAt").isNull()).isTrue();
        String path = "/api/notifications/" + notification.path("id").asText();
        get(path, register().token(), 404);
        var read = call("PATCH", path + "/read", customer.token(), null, null).expect(200);
        assertThat(read.path("readAt").asText()).isNotBlank();
        assertThat(call("PATCH", path + "/read", customer.token(), null, null).expect(200)).isEqualTo(read);
    }
}
