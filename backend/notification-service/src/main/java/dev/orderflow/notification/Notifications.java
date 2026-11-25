package dev.orderflow.notification;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

interface Notifications extends JpaRepository<Notification, UUID> {
    Optional<Notification> findByIdAndUserId(UUID id, UUID userId);

    Page<Notification> findByUserId(UUID userId, Pageable page);
}
