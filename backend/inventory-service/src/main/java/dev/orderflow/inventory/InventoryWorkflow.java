package dev.orderflow.inventory;

import dev.orderflow.common.event.EventConfiguration;
import dev.orderflow.common.event.EventStore;
import dev.orderflow.common.event.WorkflowEvent;
import dev.orderflow.common.event.WorkflowEvent.Type;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class InventoryWorkflow {
    private final Products products;
    private final JdbcTemplate jdbc;
    private final EventStore events;

    InventoryWorkflow(Products products, JdbcTemplate jdbc, EventStore events) {
        this.products = products;
        this.jdbc = jdbc;
        this.events = events;
    }

    @Transactional
    @KafkaListener(topics = EventConfiguration.WORKFLOW_TOPIC)
    public void onEvent(String payload) {
        WorkflowEvent event = events.read(payload);
        switch (event.type()) {
            case ORDER_PLACED -> {
                if (events.claim(event)) {
                    reserve(event);
                }
            }
            case ORDER_CANCELLED -> {
                if (events.claim(event)) {
                    release(event.orderId());
                }
            }
            default -> { }
        }
    }

    private void reserve(WorkflowEvent event) {
        if (jdbc.update("""
                INSERT INTO inventory_reservations (order_id, status)
                VALUES (?, 'RESERVED') ON CONFLICT DO NOTHING
                """, event.orderId()) == 0) {
            return;
        }
        List<WorkflowEvent.Item> items = event.items().stream()
                .sorted(Comparator.comparing(item -> item.productId().toString())).toList();
        List<Product> lockedProducts = new ArrayList<>(items.size());
        for (WorkflowEvent.Item item : items) {
            Product product = products.findForUpdate(item.productId()).orElse(null);
            if (product == null || !product.active || product.available < item.quantity()) {
                jdbc.update("UPDATE inventory_reservations SET status = 'REJECTED' WHERE order_id = ?", event.orderId());
                events.append(WorkflowEvent.outcome(Type.INVENTORY_REJECTED, event.orderId(), event.userId(),
                        "INSUFFICIENT_STOCK"));
                return;
            }
            lockedProducts.add(product);
        }
        for (int index = 0; index < items.size(); index++) {
            WorkflowEvent.Item item = items.get(index);
            lockedProducts.get(index).available -= item.quantity();
            jdbc.update("INSERT INTO inventory_reservation_items (order_id, product_id, quantity) VALUES (?, ?, ?)",
                    event.orderId(), item.productId(), item.quantity());
        }
        events.append(WorkflowEvent.outcome(Type.INVENTORY_RESERVED, event.orderId(), event.userId(), null));
    }

    private void release(UUID orderId) {
        if (jdbc.update("""
                UPDATE inventory_reservations SET status = 'RELEASED' WHERE order_id = ? AND status = 'RESERVED'
                """, orderId) == 0) {
            return;
        }
        var items = jdbc.query("""
                SELECT product_id, quantity FROM inventory_reservation_items WHERE order_id = ? ORDER BY product_id
                """, (result, row) -> new WorkflowEvent.Item(result.getObject("product_id", UUID.class),
                result.getInt("quantity")), orderId);
        for (WorkflowEvent.Item item : items) {
            jdbc.update("UPDATE products SET available = available + ? WHERE id = ?", item.quantity(), item.productId());
        }
    }
}
