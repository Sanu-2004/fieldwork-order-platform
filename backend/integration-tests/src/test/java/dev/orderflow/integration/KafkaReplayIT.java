package dev.orderflow.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;

class KafkaReplayIT extends LivePlatform {
    private static final String TOPIC = "order.workflow.v1";
    private static final List<String> GROUPS = List.of("inventory-service", "order-service", "notification-service");

    @Test
    void replayingOriginalBrokerRecordsDoesNotRepeatBusinessEffects() throws Exception {
        try (var consumer = new KafkaConsumer<String, String>(Map.of(
                "bootstrap.servers", KAFKA, "group.id", "replay-it-" + UUID.randomUUID(),
                "enable.auto.commit", "false"), new StringDeserializer(), new StringDeserializer());
             var producer = new KafkaProducer<String, String>(Map.of(
                     "bootstrap.servers", KAFKA, "acks", "all"), new StringSerializer(), new StringSerializer());
             var admin = Admin.create(Map.of("bootstrap.servers", KAFKA))) {
            var partitions = consumer.partitionsFor(TOPIC, Duration.ofSeconds(10)).stream()
                    .map(part -> new TopicPartition(part.topic(), part.partition())).toList();
            assertThat(partitions).isNotEmpty();
            consumer.assign(partitions);
            consumer.endOffsets(partitions).forEach((partition, offset) -> consumer.seek(partition, offset));

            var customer = register();
            var product = product(3900, 4);
            var id = order(customer, product, 2, UUID.randomUUID().toString()).path("id").asText();
            orderState(customer, id, "AWAITING_PAYMENT");
            pay(customer, id, "APPROVE", 202);
            orderState(customer, id, "CONFIRMED");
            await().atMost(Duration.ofSeconds(20)).untilAsserted(
                    () -> assertThat(inbox(customer).path("totalElements").asLong()).isEqualTo(1));

            var events = readOrderEvents(consumer, id);
            assertThat(events).hasSize(4);
            var lastOffsets = new HashMap<TopicPartition, Long>();
            for (var event : events) {
                var metadata = producer.send(new ProducerRecord<>(TOPIC, event.partition(), event.key(), event.value()))
                        .get(10, TimeUnit.SECONDS);
                lastOffsets.merge(new TopicPartition(TOPIC, metadata.partition()), metadata.offset() + 1, Math::max);
            }

            await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
                for (String group : GROUPS) {
                    var committed = admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata()
                            .get(5, TimeUnit.SECONDS);
                    for (var replay : lastOffsets.entrySet()) {
                        assertThat(committed.get(replay.getKey())).as(group).isNotNull();
                        assertThat(committed.get(replay.getKey()).offset()).as(group).isGreaterThanOrEqualTo(replay.getValue());
                    }
                }
            });

            assertThat(stock(product)).isEqualTo(2);
            assertThat(inbox(customer).path("totalElements").asLong()).isEqualTo(1);
            assertThat(get("/api/orders/" + id, customer.token(), 200).path("status").asText()).isEqualTo("CONFIRMED");
        }
    }

    private List<ConsumerRecord<String, String>> readOrderEvents(KafkaConsumer<String, String> consumer, String id) {
        var records = new ArrayList<ConsumerRecord<String, String>>();
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (records.size() < 4 && System.nanoTime() < deadline) {
            for (var record : consumer.poll(Duration.ofMillis(400))) {
                if (id.equals(record.key())) {
                    records.add(record);
                }
            }
        }
        return records;
    }
}
