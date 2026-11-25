package dev.orderflow.common.event;

import java.util.List;
import java.util.UUID;

public record WorkflowEvent(UUID id, Type type, UUID orderId, UUID userId, List<Item> items, String reason) {
    public static WorkflowEvent placed(UUID orderId, UUID userId, List<Item> items) {
        return new WorkflowEvent(UUID.randomUUID(), Type.ORDER_PLACED, orderId, userId, items, null);
    }

    public static WorkflowEvent outcome(Type type, UUID orderId, UUID userId, String reason) {
        return new WorkflowEvent(UUID.randomUUID(), type, orderId, userId, List.of(), reason);
    }

    public enum Type {
        ORDER_PLACED, INVENTORY_RESERVED, INVENTORY_REJECTED, PAYMENT_SUCCEEDED, PAYMENT_FAILED,
        ORDER_CONFIRMED, ORDER_CANCELLED
    }

    public record Item(UUID productId, int quantity) {}
}
