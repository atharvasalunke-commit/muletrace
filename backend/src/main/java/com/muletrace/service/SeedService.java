package com.muletrace.service;

import com.muletrace.repository.AccountRepository;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Puts the sample accounts into a space, and empties a space. */
@Service
public class SeedService implements ApplicationRunner {

    private final JdbcClient jdbc;
    private final AccountRepository accounts;
    private final TransactionTemplate transaction;
    private final SpaceService spaces;
    private final String sample;

    public SeedService(JdbcClient jdbc, AccountRepository accounts, TransactionTemplate transaction,
            SpaceService spaces) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.transaction = transaction;
        this.spaces = spaces;
        try {
            this.sample = new ClassPathResource("db/seed.sql").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void run(ApplicationArguments args) {
        seedIfNew(Space.SHARED);
        // users who registered before everyone had their own data
        spaces.all().forEach(this::seedIfNew);
    }

    private void seedIfNew(Space space) {
        // no accounts yet, or a database from before the newest sample accounts were added
        if (!accounts.existsById(space.id(44))) {
            reset(space);
        }
    }

    /** DELETE, not TRUNCATE, so transaction ids are never reused. The activity log is kept. */
    public void reset(Space space) {
        transaction.executeWithoutResult(status -> {
            jdbc.sql("DELETE FROM settings WHERE name = ?").param("mode:" + space.start()).update();
            delete("DELETE FROM allowlist WHERE account_id BETWEEN ? AND ?", space);
            delete("""
                    DELETE k FROM idempotency_keys k JOIN transactions t ON t.id = k.transaction_id
                    WHERE t.from_account_id BETWEEN ? AND ?""", space);
            delete("""
                    DELETE m FROM model_scores m JOIN transactions t ON t.id = m.transaction_id
                    WHERE t.from_account_id BETWEEN ? AND ?""", space);
            delete("DELETE FROM case_accounts WHERE case_id BETWEEN ? AND ?", space);
            delete("DELETE FROM fraud_cases WHERE id BETWEEN ? AND ?", space);
            delete("DELETE FROM transactions WHERE from_account_id BETWEEN ? AND ?", space);
            // accounts that came from an uploaded file
            jdbc.sql("DELETE FROM accounts WHERE id BETWEEN ? AND ?")
                    .params(space.id(UploadService.FIRST_NUMBER), space.end()).update();
            seed(space);
        });
    }

    public void seed(Space space) {
        jdbc.sql(sample).param("start", space.start()).update();
    }

    private void delete(String sql, Space space) {
        jdbc.sql(sql).params(space.start(), space.end()).update();
    }
}
