package com.muletrace.service;

import com.muletrace.dto.TransactionResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** Publishes committed transfers to Kafka (String JSON payload for cross-version safety). */
@Service
public class TransferEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(TransferEventPublisher.class);

    private final ObjectProvider<KafkaTemplate<String, String>> kafkaProvider;
    private final String topic;
    private final boolean enabled;
    private final JsonMapper json = JsonMapper.shared();

    public TransferEventPublisher(ObjectProvider<KafkaTemplate<String, String>> kafkaProvider,
            @Value("${muletrace.kafka.topic:muletrace.transfers}") String topic,
            @Value("${muletrace.kafka.enabled:true}") boolean enabled) {
        this.kafkaProvider = kafkaProvider;
        this.topic = topic;
        this.enabled = enabled;
    }

    public void publish(TransactionResponse event) {
        if (!enabled) {
            return;
        }
        KafkaTemplate<String, String> kafka = kafkaProvider.getIfAvailable();
        if (kafka == null) {
            return;
        }
        try {
            String payload = json.writeValueAsString(event);
            kafka.send(topic, String.valueOf(event.id()), payload);
        } catch (RuntimeException e) {
            log.warn("Kafka publish skipped for tx {}: {}", event.id(), e.getMessage());
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public String getTopic() {
        return topic;
    }
}
