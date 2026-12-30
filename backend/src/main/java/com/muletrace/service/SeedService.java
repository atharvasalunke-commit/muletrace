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
    private final TransactionTemplate transaction;

    public SeedService(DataSource dataSource, JdbcClient jdbc, AccountRepository accounts,
            TransactionTemplate transaction) {
        this.dataSource = dataSource;
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.transaction = transaction;
    }

    @Override
    public void run(ApplicationArguments args) {
        // a new database, or one from before the newest demo accounts were added
        if (!accounts.existsById(44L)) {
            reset();
        }
    }

    /** DELETE, not TRUNCATE, so transaction ids are never reused. */
    public void reset() {
        transaction.executeWithoutResult(status -> {
            jdbc.sql("DELETE FROM allowlist").update();
            jdbc.sql("DELETE FROM settings").update();
            jdbc.sql("DELETE FROM idempotency_keys").update();
            jdbc.sql("DELETE FROM model_scores").update();
            // the activity log is kept
            jdbc.sql("DELETE FROM case_accounts").update();
            jdbc.sql("DELETE FROM fraud_cases").update();
            jdbc.sql("DELETE FROM transactions").update();
            // accounts that came from an uploaded file
            jdbc.sql("DELETE FROM accounts WHERE id >= " + UploadService.FIRST_ID).update();
            seed();
        });
        // the old cases are gone, so numbering starts at 1 again
        jdbc.sql("ALTER TABLE fraud_cases AUTO_INCREMENT = 1").update();
    }

    private void seed() {
        new ResourceDatabasePopulator(new ClassPathResource("db/seed.sql")).execute(dataSource);
    }
}
