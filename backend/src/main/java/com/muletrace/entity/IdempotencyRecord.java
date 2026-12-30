package com.muletrace.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Entity
@Table(name = "idempotency_keys")
public class IdempotencyRecord {

    @Id
    @Column(name = "idempotency_key", length = 128)
    private String idempotencyKey;

    @Column(name = "transaction_id", nullable = false)
    private Long transactionId;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    protected IdempotencyRecord() {
    }

    public IdempotencyRecord(String idempotencyKey, Long transactionId) {
        this.idempotencyKey = idempotencyKey;
        this.transactionId = transactionId;
        this.createdAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public Long getTransactionId() {
        return transactionId;
    }
}
