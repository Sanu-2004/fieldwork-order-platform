package dev.orderflow.common.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public class EventStore {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public EventStore(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public WorkflowEvent read(String payload) {
        try {
            WorkflowEvent event = json.readValue(payload, WorkflowEvent.class);
            if (event == null || event.id() == null || event.type() == null
                    || event.orderId() == null || event.userId() == null) {
                throw new IllegalArgumentException("Workflow event is missing required fields");
            }
            if (event.type() == WorkflowEvent.Type.ORDER_PLACED) {
                validateOrderItems(event);
            }
            return event;
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Invalid workflow event", exception);
        }
    }

    private static void validateOrderItems(WorkflowEvent event) {
        var items = event.items();
        if (items == null || items.isEmpty() || items.size() > 20
                || items.stream().anyMatch(item -> item == null || item.productId() == null
                        || item.quantity() < 1 || item.quantity() > 1_000)
                || items.stream().map(WorkflowEvent.Item::productId).distinct().count() != items.size()) {
            throw new IllegalArgumentException("Order placement event has invalid items");
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean claim(WorkflowEvent event) {
        return jdbc.update("INSERT INTO processed_events (id) VALUES (?) ON CONFLICT DO NOTHING", event.id()) == 1;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void append(WorkflowEvent event) {
        try {
            jdbc.update("""
                    INSERT INTO outbox_events (id, aggregate_id, event_type, payload) VALUES (?, ?, ?, ?)
                    """, event.id(), event.orderId(), event.type().name(), json.writeValueAsString(event));
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Could not serialize workflow event", exception);
        }
    }
}
