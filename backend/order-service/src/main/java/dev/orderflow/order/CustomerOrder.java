package dev.orderflow.order;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "customer_orders")
class CustomerOrder {
    @Id
    UUID id;
    @Column(nullable = false, updatable = false)
    UUID userId;
    @Column(nullable = false, updatable = false)
    UUID requestKey;
    @Column(nullable = false, updatable = false)
    long totalCents;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    Status status;
    @Column(length = 40)
    String reason;
    @Column(nullable = false, updatable = false)
    Instant createdAt;
    @Column(nullable = false)
    Instant updatedAt;

    @ElementCollection
    @CollectionTable(name = "order_items", joinColumns = @JoinColumn(name = "order_id"))
    @OrderColumn(name = "line_number")
    List<Line> items = new ArrayList<>();

    protected CustomerOrder() {}

    enum Status { PENDING_INVENTORY, AWAITING_PAYMENT, CONFIRMED, CANCELLED }

    @Embeddable
    record Line(UUID productId, String name, long unitPriceCents, int quantity) {}
}
