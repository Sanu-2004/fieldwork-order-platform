package dev.orderflow.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import dev.orderflow.common.event.EventStore;
import dev.orderflow.common.event.WorkflowEvent.Type;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {
    private static final String INSERT = """
            INSERT INTO payments (order_id, user_id, amount_cents, currency, status, created_at)
            VALUES (?, ?, ?, ?, ?, now()) ON CONFLICT (order_id) DO NOTHING
            """;
    @Mock Payments payments;
    @Mock JdbcTemplate jdbc;
    @Mock EventStore events;
    private final UUID orderId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private PaymentService service;
    private Payment persisted;
    private final PayableOrders.OrderSnapshot order = new PayableOrders.OrderSnapshot("AWAITING_PAYMENT", 4900, "USD");

    @BeforeEach
    void setUp() {
        service = new PaymentService(payments, jdbc, events);
        persisted = new Payment();
        persisted.orderId = orderId;
        persisted.amountCents = order.totalCents();
        persisted.currency = order.currency();
        when(payments.findByOrderIdAndUserId(orderId, userId)).thenReturn(Optional.of(persisted));
    }

    @Test
    void recordedDeclineUsesTheOrderAmountAndPublishesTheFailure() {
        persisted.status = Payment.Status.FAILED;
        when(jdbc.update(INSERT, orderId, userId, 4900L, "USD", "FAILED")).thenReturn(1);

        var result = service.record(userId, new PaymentController.PayRequest(orderId, PaymentController.Simulation.DECLINE), order);

        assertThat(result.amountCents()).isEqualTo(4900);
        verify(events).append(argThat(event -> event.type() == Type.PAYMENT_FAILED
                && event.orderId().equals(orderId) && "PAYMENT_DECLINED".equals(event.reason())));
    }

    @Test
    void concurrentDuplicateReturnsStoredOutcomeAndDoesNotPublish() {
        persisted.status = Payment.Status.SUCCEEDED;
        when(jdbc.update(INSERT, orderId, userId, 4900L, "USD", "FAILED")).thenReturn(0);

        var result = service.record(userId, new PaymentController.PayRequest(orderId, PaymentController.Simulation.DECLINE), order);

        assertThat(result.status()).isEqualTo(Payment.Status.SUCCEEDED);
        verifyNoInteractions(events);
    }
}
