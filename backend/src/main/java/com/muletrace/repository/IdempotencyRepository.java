package com.muletrace.repository;

import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class IdempotencyRepository {

    private final JdbcClient jdbc;

    public IdempotencyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Long> transactionFor(String key) {
        return jdbc.sql("SELECT transaction_id FROM idempotency_keys WHERE idempotency_key = ?")
                .param(key).query(Long.class).optional();
    }

    public void save(String key, long transactionId) {
        jdbc.sql("INSERT INTO idempotency_keys (idempotency_key, transaction_id) VALUES (?, ?)")
                .params(key, transactionId).update();
    }
}
