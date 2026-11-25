package dev.orderflow.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.orderflow.common.event.EventStore;
import dev.orderflow.common.event.WorkflowEvent;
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
class OrderWorkflowTest {
    @Mock Orders orders;
    @Mock EventStore events;
    @Mock JdbcTemplate jdbc;

    private final UUID orderId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private OrderService service;
    private CustomerOrder order;

    @BeforeEach
    void setUp() {
        service = new OrderService(orders, events, jdbc);
        order = new CustomerOrder();
        order.id = orderId;
        order.userId = userId;
        order.status = CustomerOrder.Status.AWAITING_PAYMENT;
    }

    @Test
    void declinedPaymentCancelsOrderAndEmitsCancellation() {
        var event = WorkflowEvent.outcome(Type.PAYMENT_FAILED, orderId, userId, "PAYMENT_DECLINED");
        when(events.read("event")).thenReturn(event);
        when(events.claim(event)).thenReturn(true);
        when(orders.findForUpdate(orderId)).thenReturn(Optional.of(order));

        service.onEvent("event");

        assertThat(order.status).isEqualTo(CustomerOrder.Status.CANCELLED);
        assertThat(order.reason).isEqualTo("PAYMENT_DECLINED");
        verify(events).append(argThat(outcome -> outcome.type() == Type.ORDER_CANCELLED
                && orderId.equals(outcome.orderId()) && "PAYMENT_DECLINED".equals(outcome.reason())));
    }

    @Test
    void previouslyClaimedEventDoesNotChangeOrder() {
        var event = WorkflowEvent.outcome(Type.PAYMENT_SUCCEEDED, orderId, userId, null);
        when(events.read("event")).thenReturn(event);
        when(events.claim(event)).thenReturn(false);

        service.onEvent("event");

        assertThat(order.status).isEqualTo(CustomerOrder.Status.AWAITING_PAYMENT);
        verify(orders, never()).findForUpdate(any());
        verify(events, never()).append(any());
    }

    @Test
    void lateInventoryEventDoesNotOverwriteTerminalState() {
        order.status = CustomerOrder.Status.CONFIRMED;
        var event = WorkflowEvent.outcome(Type.INVENTORY_REJECTED, orderId, userId, "INSUFFICIENT_STOCK");
        when(events.read("event")).thenReturn(event);
        when(events.claim(event)).thenReturn(true);
        when(orders.findForUpdate(orderId)).thenReturn(Optional.of(order));

        service.onEvent("event");

        assertThat(order.status).isEqualTo(CustomerOrder.Status.CONFIRMED);
        verify(events, never()).append(any());
    }
}
