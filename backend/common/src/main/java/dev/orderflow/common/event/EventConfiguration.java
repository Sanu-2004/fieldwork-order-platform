package dev.orderflow.common.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.util.backoff.FixedBackOff;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class EventConfiguration {
    public static final String WORKFLOW_TOPIC = "order.workflow.v1";
    public static final String DEAD_LETTER_TOPIC = "order.workflow.v1.dlt";

    @Bean
    NewTopic workflowTopic() {
        return TopicBuilder.name(WORKFLOW_TOPIC).partitions(3).replicas(1).build();
    }

    @Bean
    NewTopic deadLetterTopic() {
        return TopicBuilder.name(DEAD_LETTER_TOPIC).partitions(3).replicas(1).build();
    }

    @Bean
    EventStore eventStore(JdbcTemplate jdbc, ObjectMapper json) {
        return new EventStore(jdbc, json);
    }

    @Bean
    OutboxPublisher outboxPublisher(JdbcTemplate jdbc, KafkaTemplate<String, String> kafka,
                                    PlatformTransactionManager transactions, MeterRegistry metrics) {
        return new OutboxPublisher(jdbc, kafka, transactions, metrics);
    }

    @Bean
    DefaultErrorHandler workflowErrors(KafkaTemplate<String, String> kafka, MeterRegistry metrics) {
        var deadLetters = new DeadLetterPublishingRecoverer(kafka,
                (record, exception) -> new TopicPartition(DEAD_LETTER_TOPIC, record.partition()));
        deadLetters.setFailIfSendResultIsError(true);
        var deadLetterCount = metrics.counter("workflow.events.deadlettered");
        var handler = new DefaultErrorHandler((record, exception) -> {
            deadLetters.accept(record, exception);
            deadLetterCount.increment();
        }, new FixedBackOff(1_000, 3));
        handler.addNotRetryableExceptions(IllegalArgumentException.class);
        return handler;
    }
}
