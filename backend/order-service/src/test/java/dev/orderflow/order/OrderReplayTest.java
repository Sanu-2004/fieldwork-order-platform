package dev.orderflow.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import dev.orderflow.common.event.EventStore;
import dev.orderflow.common.event.WorkflowEvent;
import dev.orderflow.common.http.ApiException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

@ExtendWith(MockitoExtension.class)
class OrderReplayTest {
    @Mock Orders orders;
    @Mock EventStore events;
    @Mock JdbcTemplate jdbc;
    private final UUID user = UUID.randomUUID();
    private final UUID key = UUID.randomUUID();
    private final UUID product = UUID.randomUUID();
    private final CustomerOrder order = new CustomerOrder();
    private OrderService service;

    @BeforeEach
    void setUp() {
        order.id = UUID.randomUUID();
        order.status = CustomerOrder.Status.AWAITING_PAYMENT;
        order.totalCents = 2400;
        order.items.add(new CustomerOrder.Line(product, "Product", 1200, 2));
        service = new OrderService(orders, events, jdbc);
        when(orders.findByUserIdAndRequestKey(user, key)).thenReturn(Optional.of(order));
    }

    @Test
    void identicalReplayUsesTheOriginalAmountWithoutPublishing() {
        var result = service.findReplay(user, key, List.of(new WorkflowEvent.Item(product, 2))).orElseThrow();

        assertThat(result.id()).isEqualTo(order.id);
        assertThat(result.totalCents()).isEqualTo(2400);
        verifyNoInteractions(events, jdbc);
    }

    @Test
    void changingQuantityWithTheSameKeyIsAConflict() {
        assertThatThrownBy(() -> service.findReplay(user, key, List.of(new WorkflowEvent.Item(product, 3))))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(HttpStatus.CONFLICT));
        verifyNoInteractions(events, jdbc);
    }
}
