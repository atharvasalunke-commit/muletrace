package com.muletrace.service;

import com.muletrace.repository.AccountRepository;
import javax.sql.DataSource;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SeedService implements ApplicationRunner {

    private final DataSource dataSource;
    private final JdbcClient jdbc;
    private final AccountRepository accounts;
    private final SettingsService settings;
    private final AuditLogService audit;
    private final TransactionTemplate transaction;

    public SeedService(DataSource dataSource, JdbcClient jdbc, AccountRepository accounts,
            SettingsService settings, AuditLogService audit, TransactionTemplate transaction) {
        this.dataSource = dataSource;
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.settings = settings;
        this.audit = audit;
        this.transaction = transaction;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (accounts.count() == 0) {
            seed();
        }
    }

    /** DELETE, not TRUNCATE, so transaction ids are never reused. audit_logs is immutable and kept. */
    public void reset() {
        transaction.executeWithoutResult(status -> {
            jdbc.sql("DELETE FROM release_requests").update();
            jdbc.sql("DELETE FROM idempotency_keys").update();
            jdbc.sql("DELETE FROM allowlisted_accounts").update();
            jdbc.sql("DELETE FROM case_accounts").update();
            jdbc.sql("DELETE FROM fraud_cases").update();
            jdbc.sql("DELETE FROM transactions").update();
            seed();
            settings.resetDefault();
            audit.record("RESET", "system", null, null, "Demo balances and cases reset (audit trail preserved)");
        });
    }

    private void seed() {
        new ResourceDatabasePopulator(new ClassPathResource("db/seed.sql")).execute(dataSource);
    }
}
