package dev.orderflow.common.event;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.common.KafkaException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

public class OutboxPublisher {
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transaction;
    private final MeterRegistry metrics;

    public OutboxPublisher(JdbcTemplate jdbc, KafkaTemplate<String, String> kafka,
                           PlatformTransactionManager transactions, MeterRegistry metrics) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.transaction = new TransactionTemplate(transactions);
        this.metrics = metrics;
        Gauge.builder("workflow.outbox.pending", jdbc,
                database -> database.queryForObject("SELECT count(*) FROM outbox_events", Long.class))
                .register(metrics);
        metrics.counter("workflow.outbox.retries");
    }

    @Scheduled(fixedDelayString = "${app.outbox.poll-delay-ms:500}")
    public void publishReadyEvents() {
        for (int index = 0; index < 25; index++) {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            String eventType = transaction.execute(status -> publishNext());
            if (eventType == null) {
                return;
            }
            if (!eventType.isEmpty()) {
                metrics.counter("workflow.events.published", "event_type", eventType).increment();
            }
        }
    }

    private String publishNext() {
        var rows = jdbc.query("""
                SELECT id, aggregate_id, event_type, payload FROM outbox_events
                WHERE available_at <= now() ORDER BY available_at, created_at, id
                LIMIT 1 FOR UPDATE SKIP LOCKED
                """, (result, index) -> new PendingEvent(result.getObject("id", UUID.class),
                result.getObject("aggregate_id", UUID.class), result.getString("event_type"),
                result.getString("payload")));
        if (rows.isEmpty()) {
            return null;
        }

        PendingEvent event = rows.getFirst();
        try {
            kafka.send(EventConfiguration.WORKFLOW_TOPIC, event.aggregateId().toString(), event.payload())
                    .get(6, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Outbox publisher interrupted", exception);
        } catch (ExecutionException | TimeoutException | KafkaException |
                 org.springframework.kafka.KafkaException exception) {
            jdbc.update("""
                    UPDATE outbox_events SET attempts = attempts + 1,
                        available_at = now() + LEAST(60, 2 << LEAST(attempts, 5)) * interval '1 second'
                    WHERE id = ?
                    """, event.id());
            metrics.counter("workflow.outbox.retries").increment();
            log.warn("Could not publish outbox event {}: {}", event.id(), exception.toString());
            return "";
        }
        jdbc.update("DELETE FROM outbox_events WHERE id = ?", event.id());
        return event.type();
    }

    private record PendingEvent(UUID id, UUID aggregateId, String type, String payload) {}
}
