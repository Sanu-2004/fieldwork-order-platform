package dev.orderflow.notification;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import dev.orderflow.common.event.EventStore;
import dev.orderflow.common.event.WorkflowEvent;
import dev.orderflow.common.event.WorkflowEvent.Type;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

@ExtendWith(MockitoExtension.class)
class NotificationServiceTest {
    private static final String INSERT = """
            INSERT INTO notifications (id, user_id, order_id, type, message, created_at)
            VALUES (?, ?, ?, ?, ?, now()) ON CONFLICT (order_id) DO NOTHING
            """;
    @Mock Notifications notifications;
    @Mock EventStore events;
    @Mock JdbcTemplate jdbc;
    private final UUID order = UUID.randomUUID();
    private final UUID customer = UUID.randomUUID();
    private NotificationService service;

    @BeforeEach
    void setUp() {
        service = new NotificationService(notifications, events, jdbc);
    }

    @Test
    void terminalEventCreatesAnInboxMessageForTheOrderOwner() {
        var event = WorkflowEvent.outcome(Type.ORDER_CONFIRMED, order, customer, null);
        when(events.read("event")).thenReturn(event);
        when(events.claim(event)).thenReturn(true);

        service.onEvent("event");

        verify(jdbc).update(eq(INSERT), any(UUID.class), eq(customer), eq(order), eq("ORDER_CONFIRMED"),
                eq("Your order is confirmed."));
    }

    @Test
    void redeliveryDoesNotWriteAnotherMessage() {
        var event = WorkflowEvent.outcome(Type.ORDER_CANCELLED, order, customer, "PAYMENT_DECLINED");
        when(events.read("event")).thenReturn(event);
        when(events.claim(event)).thenReturn(false);

        service.onEvent("event");

        verifyNoInteractions(jdbc);
    }

    @Test
    void intermediateEventDoesNotClaimAnInboxMessage() {
        var event = WorkflowEvent.outcome(Type.INVENTORY_RESERVED, order, customer, null);
        when(events.read("event")).thenReturn(event);

        service.onEvent("event");

        verify(events, never()).claim(any());
        verifyNoInteractions(jdbc);
    }
}
