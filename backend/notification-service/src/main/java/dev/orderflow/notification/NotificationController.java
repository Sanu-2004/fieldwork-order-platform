package dev.orderflow.notification;

import dev.orderflow.common.event.WorkflowEvent.Type;
import dev.orderflow.common.http.PageResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/notifications")
class NotificationController {
    private final NotificationService notifications;

    NotificationController(NotificationService notifications) {
        this.notifications = notifications;
    }

    @GetMapping
    PageResponse<NotificationView> list(@AuthenticationPrincipal Jwt jwt,
                                       @RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int page,
                                       @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return notifications.list(UUID.fromString(jwt.getSubject()), page, size);
    }

    @GetMapping("/{id}")
    NotificationView get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return notifications.get(UUID.fromString(jwt.getSubject()), id);
    }

    @PatchMapping("/{id}/read")
    NotificationView markRead(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return notifications.markRead(UUID.fromString(jwt.getSubject()), id);
    }

    record NotificationView(UUID id, UUID orderId, Type type, String message, Instant createdAt, Instant readAt) {
        static NotificationView of(Notification notification) {
            return new NotificationView(notification.id, notification.orderId, notification.type,
                    notification.message, notification.createdAt, notification.readAt);
        }
    }
}
