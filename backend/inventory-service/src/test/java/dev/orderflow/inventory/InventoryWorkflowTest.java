package dev.orderflow.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.orderflow.common.event.EventStore;
import dev.orderflow.common.event.WorkflowEvent;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

@ExtendWith(MockitoExtension.class)
class InventoryWorkflowTest {
    @Mock Products products;
    @Mock JdbcTemplate jdbc;
    @Mock EventStore events;

    @Test
    void shortageInOneLineLeavesAllStockUntouched() {
        UUID firstId = new UUID(0, 1);
        UUID secondId = new UUID(0, 2);
        UUID orderId = UUID.randomUUID();
        var first = new Product();
        first.active = true;
        first.available = 10;
        var second = new Product();
        second.active = true;
        second.available = 1;
        var reservation = WorkflowEvent.placed(orderId, UUID.randomUUID(), List.of(
                new WorkflowEvent.Item(firstId, 4), new WorkflowEvent.Item(secondId, 2)));
        when(events.read("event")).thenReturn(reservation);
        when(events.claim(reservation)).thenReturn(true);
        when(jdbc.update("""
                INSERT INTO inventory_reservations (order_id, status)
                VALUES (?, 'RESERVED') ON CONFLICT DO NOTHING
                """, orderId)).thenReturn(1);
        when(products.findForUpdate(firstId)).thenReturn(Optional.of(first));
        when(products.findForUpdate(secondId)).thenReturn(Optional.of(second));

        new InventoryWorkflow(products, jdbc, events).onEvent("event");

        assertThat(first.available).isEqualTo(10);
        assertThat(second.available).isEqualTo(1);
        verify(events).append(argThat(event -> event.type() == WorkflowEvent.Type.INVENTORY_REJECTED
                && event.orderId().equals(orderId)));
    }
}
