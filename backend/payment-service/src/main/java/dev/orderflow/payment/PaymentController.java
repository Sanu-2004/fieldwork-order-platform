package dev.orderflow.payment;

import dev.orderflow.common.http.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/payments")
class PaymentController {
    private final PaymentService payments;
    private final PayableOrders orders;

    PaymentController(PaymentService payments, PayableOrders orders) {
        this.payments = payments;
        this.orders = orders;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    PaymentView pay(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PayRequest input) {
        UUID userId = UUID.fromString(jwt.getSubject());
        var prior = payments.find(userId, input.orderId());
        if (prior.isPresent()) {
            return prior.get();
        }
        var order = orders.get(input.orderId(), jwt.getTokenValue());
        if (!order.status().equals("AWAITING_PAYMENT")) {
            return payments.find(userId, input.orderId()).orElseThrow(
                    () -> new ApiException(HttpStatus.CONFLICT, "The order is not awaiting payment."));
        }
        return payments.record(userId, input, order);
    }

    @GetMapping("/{orderId}")
    PaymentView get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID orderId) {
        return payments.get(UUID.fromString(jwt.getSubject()), orderId);
    }

    enum Simulation { APPROVE, DECLINE }

    record PayRequest(@NotNull UUID orderId, @NotNull Simulation simulation) {}

    record PaymentView(UUID orderId, long amountCents, String currency, Payment.Status status, Instant createdAt) {
        static PaymentView of(Payment payment) {
            return new PaymentView(payment.orderId, payment.amountCents, payment.currency,
                    payment.status, payment.createdAt);
        }
    }
}
