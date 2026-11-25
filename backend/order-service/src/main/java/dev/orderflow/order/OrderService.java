package dev.orderflow.order;

import dev.orderflow.common.event.EventConfiguration;
import dev.orderflow.common.event.EventStore;
import dev.orderflow.common.event.WorkflowEvent;
import dev.orderflow.common.event.WorkflowEvent.Type;
import dev.orderflow.common.http.ApiException;
import dev.orderflow.common.http.PageResponse;
import dev.orderflow.order.CustomerOrder.Status;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class OrderService {
    private final Orders orders;
    private final EventStore events;
    private final JdbcTemplate jdbc;

    OrderService(Orders orders, EventStore events, JdbcTemplate jdbc) {
        this.orders = orders;
        this.events = events;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public Optional<OrderController.OrderView> findReplay(UUID userId, UUID requestKey, List<WorkflowEvent.Item> items) {
        return orders.findByUserIdAndRequestKey(userId, requestKey).map(order -> replay(order, items));
    }

    @Transactional
    public OrderController.OrderView create(UUID userId, UUID requestKey, List<CustomerOrder.Line> lines,
                                           List<WorkflowEvent.Item> items) {
        UUID id = UUID.randomUUID();
        long totalCents = lines.stream().mapToLong(line -> line.unitPriceCents() * line.quantity()).sum();
        int inserted = jdbc.update("""
                INSERT INTO customer_orders (id, user_id, request_key, total_cents, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'PENDING_INVENTORY', now(), now())
                ON CONFLICT (user_id, request_key) DO NOTHING
                """, id, userId, requestKey, totalCents);

        if (inserted == 0) {
            return replay(orders.findByUserIdAndRequestKey(userId, requestKey).orElseThrow(), items);
        }

        CustomerOrder order = orders.findById(id).orElseThrow();
        order.items.addAll(lines);
        events.append(WorkflowEvent.placed(order.id, order.userId, items));
        return OrderController.OrderView.of(order);
    }

    @Transactional(readOnly = true)
    public OrderController.OrderView get(UUID userId, UUID orderId) {
        return orders.findByIdAndUserId(orderId, userId).map(OrderController.OrderView::of)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Order not found."));
    }

    @Transactional(readOnly = true)
    public OrderController.OrderView getByRequestKey(UUID userId, UUID requestKey) {
        return orders.findByUserIdAndRequestKey(userId, requestKey).map(OrderController.OrderView::of)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Order not found."));
    }

    @Transactional(readOnly = true)
    public PageResponse<OrderController.OrderSummary> list(UUID userId, int page, int size) {
        var rows = orders.findByUserId(userId, PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id")));
        return PageResponse.from(rows, OrderController.OrderSummary::of);
    }

    @Transactional
    @KafkaListener(topics = EventConfiguration.WORKFLOW_TOPIC)
    public void onEvent(String payload) {
        WorkflowEvent event = events.read(payload);
        Status required;
        Status next;
        switch (event.type()) {
            case INVENTORY_RESERVED -> {
                required = Status.PENDING_INVENTORY;
                next = Status.AWAITING_PAYMENT;
            }
            case INVENTORY_REJECTED -> {
                required = Status.PENDING_INVENTORY;
                next = Status.CANCELLED;
            }
            case PAYMENT_SUCCEEDED -> {
                required = Status.AWAITING_PAYMENT;
                next = Status.CONFIRMED;
            }
            case PAYMENT_FAILED -> {
                required = Status.AWAITING_PAYMENT;
                next = Status.CANCELLED;
            }
            default -> { return; }
        }

        if (!events.claim(event)) {
            return;
        }
        var order = orders.findForUpdate(event.orderId()).orElseThrow(
                () -> new IllegalStateException("Workflow order does not exist"));
        if (order.status != required) {
            return;
        }
        order.status = next;
        order.reason = event.reason();
        order.updatedAt = Instant.now();
        if (next == Status.CONFIRMED || next == Status.CANCELLED) {
            Type outcome = next == Status.CONFIRMED ? Type.ORDER_CONFIRMED : Type.ORDER_CANCELLED;
            events.append(WorkflowEvent.outcome(outcome, order.id, order.userId, order.reason));
        }
    }

    private OrderController.OrderView replay(CustomerOrder order, List<WorkflowEvent.Item> items) {
        var original = order.items.stream()
                .map(line -> new WorkflowEvent.Item(line.productId(), line.quantity())).toList();
        if (!original.equals(items)) {
            throw new ApiException(HttpStatus.CONFLICT, "This idempotency key was already used with different items.");
        }
        return OrderController.OrderView.of(order);
    }
}
