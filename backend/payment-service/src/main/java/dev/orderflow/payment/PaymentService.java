package dev.orderflow.payment;

import dev.orderflow.common.event.EventStore;
import dev.orderflow.common.event.WorkflowEvent;
import dev.orderflow.common.event.WorkflowEvent.Type;
import dev.orderflow.common.http.ApiException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class PaymentService {
    private final Payments payments;
    private final JdbcTemplate jdbc;
    private final EventStore events;

    PaymentService(Payments payments, JdbcTemplate jdbc, EventStore events) {
        this.payments = payments;
        this.jdbc = jdbc;
        this.events = events;
    }

    Optional<PaymentController.PaymentView> find(UUID userId, UUID orderId) {
        return payments.findByOrderIdAndUserId(orderId, userId).map(PaymentController.PaymentView::of);
    }

    PaymentController.PaymentView get(UUID userId, UUID orderId) {
        return find(userId, orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Payment not found."));
    }

    @Transactional
    public PaymentController.PaymentView record(UUID userId, PaymentController.PayRequest input,
                                                 PayableOrders.OrderSnapshot order) {
        boolean approved = input.simulation() == PaymentController.Simulation.APPROVE;
        var status = approved ? Payment.Status.SUCCEEDED : Payment.Status.FAILED;
        int inserted = jdbc.update("""
                INSERT INTO payments (order_id, user_id, amount_cents, currency, status, created_at)
                VALUES (?, ?, ?, ?, ?, now()) ON CONFLICT (order_id) DO NOTHING
                """, input.orderId(), userId, order.totalCents(), order.currency(), status.name());
        if (inserted == 1) {
            events.append(WorkflowEvent.outcome(approved ? Type.PAYMENT_SUCCEEDED : Type.PAYMENT_FAILED,
                    input.orderId(), userId, approved ? null : "PAYMENT_DECLINED"));
        }
        return get(userId, input.orderId());
    }
}
