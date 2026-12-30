package com.muletrace.service;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;

/** Consumes transfer events from Kafka for live pipeline observability and audit telemetry. */
@Service
public class TransferEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(TransferEventConsumer.class);

    private final AtomicLong consumedCount = new AtomicLong();
    private volatile Instant lastEventAt;

    @KafkaListener(topics = "${muletrace.kafka.topic:muletrace.transfers}", groupId = "muletrace-audit")
    public void onTransfer(String payload) {
        long count = consumedCount.incrementAndGet();
        lastEventAt = Instant.now();
        log.debug("Consumed Kafka transfer event #{}: {}", count, payload);
    }

    public long consumedCount() {
        return consumedCount.get();
    }

    public Instant lastEventAt() {
        return lastEventAt;
    }
}
