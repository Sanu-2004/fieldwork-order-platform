package dev.orderflow.notification;

import dev.orderflow.common.event.WorkflowEvent.Type;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "notifications")
class Notification {
    @Id
    UUID id;
    @Column(nullable = false)
    UUID userId;
    @Column(nullable = false)
    UUID orderId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    Type type;
    @Column(nullable = false, length = 200)
    String message;
    @Column(nullable = false)
    Instant createdAt;
    Instant readAt;

    protected Notification() {}
}
