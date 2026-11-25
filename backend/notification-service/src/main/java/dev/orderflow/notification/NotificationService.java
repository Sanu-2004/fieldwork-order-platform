package dev.orderflow.notification;

import dev.orderflow.common.event.EventConfiguration;
import dev.orderflow.common.event.EventStore;
import dev.orderflow.common.event.WorkflowEvent.Type;
import dev.orderflow.common.http.ApiException;
import dev.orderflow.common.http.PageResponse;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class NotificationService {
    private final Notifications notifications;
    private final EventStore events;
    private final JdbcTemplate jdbc;

    NotificationService(Notifications notifications, EventStore events, JdbcTemplate jdbc) {
        this.notifications = notifications;
        this.events = events;
        this.jdbc = jdbc;
    }

    @Transactional
    @KafkaListener(topics = EventConfiguration.WORKFLOW_TOPIC)
    public void onEvent(String payload) {
        var event = events.read(payload);
        String message = switch (event.type()) {
            case ORDER_CONFIRMED -> "Your order is confirmed.";
            case ORDER_CANCELLED -> "Your order was cancelled.";
            default -> null;
        };
        if (message != null && events.claim(event)) {
            jdbc.update("""
                    INSERT INTO notifications (id, user_id, order_id, type, message, created_at)
                    VALUES (?, ?, ?, ?, ?, now()) ON CONFLICT (order_id) DO NOTHING
                    """, UUID.randomUUID(), event.userId(), event.orderId(), event.type().name(), message);
        }
    }

    PageResponse<NotificationController.NotificationView> list(UUID userId, int page, int size) {
        var rows = notifications.findByUserId(userId, PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id")));
        return PageResponse.from(rows, NotificationController.NotificationView::of);
    }

    NotificationController.NotificationView get(UUID userId, UUID id) {
        return notifications.findByIdAndUserId(id, userId).map(NotificationController.NotificationView::of)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Notification not found."));
    }

    @Transactional
    public NotificationController.NotificationView markRead(UUID userId, UUID id) {
        jdbc.update("UPDATE notifications SET read_at = now() WHERE id = ? AND user_id = ? AND read_at IS NULL",
                id, userId);
        return get(userId, id);
    }
}
