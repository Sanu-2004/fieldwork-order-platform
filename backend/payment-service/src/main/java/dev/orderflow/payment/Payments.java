package dev.orderflow.payment;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface Payments extends JpaRepository<Payment, UUID> {
    Optional<Payment> findByOrderIdAndUserId(UUID orderId, UUID userId);
}
