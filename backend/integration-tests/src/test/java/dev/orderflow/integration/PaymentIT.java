package dev.orderflow.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PaymentIT extends LivePlatform {
    @Test
    void approvedPaymentsUseTheOrderPriceAndKeepTheFirstAttempt() throws Exception {
        var customer = register();
        var product = product(3299, 6);
        String id = order(customer, product, 3, UUID.randomUUID().toString()).path("id").asText();
        orderState(customer, id, "AWAITING_PAYMENT");
        pay(register(), id, "APPROVE", 404);

        var payment = pay(customer, id, "APPROVE", 202);
        assertThat(payment.path("amountCents").asLong()).isEqualTo(9897);
        assertThat(payment.path("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(pay(customer, id, "DECLINE", 202)).isEqualTo(payment);
        assertThat(get("/api/payments/" + id, customer.token(), 200)).isEqualTo(payment);
        orderState(customer, id, "CONFIRMED");
        assertThat(stock(product)).isEqualTo(3);
    }

    @Test
    void declinedPaymentsCancelTheOrderAndReleaseReservedUnits() throws Exception {
        var customer = register();
        var product = product(1200, 4);
        String id = order(customer, product, 2, UUID.randomUUID().toString()).path("id").asText();
        orderState(customer, id, "AWAITING_PAYMENT");
        assertThat(stock(product)).isEqualTo(2);
        assertThat(pay(customer, id, "DECLINE", 202).path("status").asText()).isEqualTo("FAILED");
        assertThat(orderState(customer, id, "CANCELLED").path("reason").asText()).isEqualTo("PAYMENT_DECLINED");
        await().atMost(Duration.ofSeconds(25)).untilAsserted(() -> assertThat(stock(product)).isEqualTo(4));
    }
}
