package dev.orderflow.payment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payments")
class Payment {
    @Id
    UUID orderId;
    @Column(nullable = false)
    UUID userId;
    @Column(nullable = false)
    long amountCents;
    @Column(nullable = false, length = 3)
    String currency;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    Status status;
    @Column(nullable = false)
    Instant createdAt;

    protected Payment() {}

    enum Status { SUCCEEDED, FAILED }
}
