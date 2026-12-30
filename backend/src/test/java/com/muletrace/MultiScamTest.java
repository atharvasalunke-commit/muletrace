package com.muletrace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class MultiScamTest extends BackendTest {

    /** Waits until the scam has finished, which is when the next one is accepted. */
    private void runNextScam() throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (mvc.perform(post("/api/simulator/scam")).andReturn().getResponse().getStatus() != 200) {
            assertThat(System.nanoTime()).isLessThan(deadline);
            Thread.sleep(50);
        }
    }

    private void waitFor(int transactions) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (System.nanoTime() < deadline
                && jdbc.sql("SELECT COUNT(*) FROM transactions").query(Integer.class).single() < transactions) {
            Thread.sleep(50);
        }
        Thread.sleep(500);
    }

    @Test
    void eachScamMakesItsOwnCaseNumberedFromOne() throws Exception {
        runNextScam();
        runNextScam();
        runNextScam();
        waitFor(21);

        assertThat(jdbc.sql("""
                SELECT CONCAT(c.id, ':', c.suspect_account_id, ':', FLOOR(SUM(a.held_amount)))
                FROM fraud_cases c JOIN accounts a ON a.id IN
                    (SELECT account_id FROM case_accounts WHERE case_id = c.id)
                GROUP BY c.id, c.suspect_account_id ORDER BY c.id
                """).query(String.class).list())
                .containsExactly("1:2:42000", "2:33:50000", "3:40:55000");
        mvc.perform(post("/api/simulator/scam")).andExpect(status().isConflict());
    }
}
