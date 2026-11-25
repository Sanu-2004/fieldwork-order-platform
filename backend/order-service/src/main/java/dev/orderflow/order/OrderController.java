package dev.orderflow.order;

import dev.orderflow.common.event.WorkflowEvent;
import dev.orderflow.common.http.ApiException;
import dev.orderflow.common.http.PageResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orders")
class OrderController {
    private final OrderService orders;
    private final InventoryClient inventory;

    OrderController(OrderService orders, InventoryClient inventory) {
        this.orders = orders;
        this.inventory = inventory;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    OrderView place(@AuthenticationPrincipal Jwt jwt, @RequestHeader("Idempotency-Key") UUID requestKey,
                    @Valid @RequestBody PlaceOrder input) {
        UUID userId = UUID.fromString(jwt.getSubject());
        var requested = uniqueLines(input).stream()
                .sorted(Comparator.comparing(line -> line.productId().toString())).toList();
        var items = requested.stream()
                .map(line -> new WorkflowEvent.Item(line.productId(), line.quantity()))
                .toList();
        var ids = requested.stream().map(LineRequest::productId).toList();

        var prior = orders.findReplay(userId, requestKey, items);
        if (prior.isPresent()) {
            return prior.get();
        }
        var quotes = inventory.quote(ids, jwt.getTokenValue());
        if (!quotes.keySet().containsAll(ids)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "One or more products are unavailable.");
        }
        var lines = requested.stream().map(item -> {
            var quote = quotes.get(item.productId());
            if (item.expectedUnitPriceCents() != null && item.expectedUnitPriceCents() != quote.unitPriceCents()) {
                throw new ApiException(HttpStatus.CONFLICT, "A product price changed. Review the updated checkout quote.");
            }
            return new CustomerOrder.Line(item.productId(), quote.name(), quote.unitPriceCents(), item.quantity());
        }).toList();
        return orders.create(userId, requestKey, lines, items);
    }

    @PostMapping("/quote")
    CheckoutQuote quote(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PlaceOrder input) {
        var requested = uniqueLines(input);
        var quotes = inventory.quote(requested.stream().map(LineRequest::productId).toList(), jwt.getTokenValue());
        var items = requested.stream().map(line -> QuoteLine.from(line, quotes.get(line.productId()))).toList();
        long total = items.stream().filter(item -> item.unitPriceCents() != null)
                .mapToLong(item -> item.unitPriceCents() * item.quantity()).sum();
        boolean canCheckout = items.stream().allMatch(item -> item.status() == Availability.AVAILABLE);
        return new CheckoutQuote(items, total, "USD", canCheckout);
    }

    private static List<LineRequest> uniqueLines(PlaceOrder input) {
        if (input.items().stream().map(LineRequest::productId).distinct().count() != input.items().size()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Each product may occur only once in an order.");
        }
        return input.items();
    }

    @GetMapping("/{id}")
    OrderView get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return orders.get(UUID.fromString(jwt.getSubject()), id);
    }

    @GetMapping("/by-key/{key}")
    OrderView getByRequestKey(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID key) {
        return orders.getByRequestKey(UUID.fromString(jwt.getSubject()), key);
    }

    @GetMapping
    PageResponse<OrderSummary> list(@AuthenticationPrincipal Jwt jwt,
                                    @RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int page,
                                    @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return orders.list(UUID.fromString(jwt.getSubject()), page, size);
    }

    record PlaceOrder(@NotNull @Size(min = 1, max = 20) List<@NotNull @Valid LineRequest> items) {}
    record LineRequest(@NotNull UUID productId, @Min(1) @Max(1000) int quantity,
                       @Min(1) @Max(100_000_000) Long expectedUnitPriceCents) {}

    enum Availability { AVAILABLE, INSUFFICIENT_STOCK, UNAVAILABLE }

    record QuoteLine(UUID productId, String name, int quantity, Long unitPriceCents, long available,
                     Availability status) {
        static QuoteLine from(LineRequest line, InventoryClient.Quote quote) {
            if (quote == null) {
                return new QuoteLine(line.productId(), null, line.quantity(), null, 0, Availability.UNAVAILABLE);
            }
            var status = quote.available() >= line.quantity() ? Availability.AVAILABLE : Availability.INSUFFICIENT_STOCK;
            return new QuoteLine(line.productId(), quote.name(), line.quantity(), quote.unitPriceCents(), quote.available(),
                    status);
        }
    }

    record CheckoutQuote(List<QuoteLine> items, long totalCents, String currency, boolean canCheckout) {}

    record OrderView(UUID id, CustomerOrder.Status status, long totalCents, String currency, String reason,
                     Instant createdAt, Instant updatedAt, List<CustomerOrder.Line> items) {
        static OrderView of(CustomerOrder order) {
            return new OrderView(order.id, order.status, order.totalCents, "USD", order.reason,
                    order.createdAt, order.updatedAt, List.copyOf(order.items));
        }
    }

    record OrderSummary(UUID id, CustomerOrder.Status status, long totalCents, String currency, String reason,
                        Instant createdAt, Instant updatedAt) {
        static OrderSummary of(CustomerOrder order) {
            return new OrderSummary(order.id, order.status, order.totalCents, "USD", order.reason,
                    order.createdAt, order.updatedAt);
        }
    }
}
