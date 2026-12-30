package com.muletrace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class ScamDemoTest extends BackendTest {

    private int count() {
        return jdbc.sql("SELECT COUNT(*) FROM transactions").query(Integer.class).single();
    }

    @Test
    void onlyTheFourthSplitIsFlagged() throws Exception {
        mvc.perform(post("/api/simulator/scam")).andExpect(status().isOk());
        mvc.perform(post("/api/simulator/scam")).andExpect(status().isConflict());

        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        // the 7th transfer is saved before it is scored, so wait for its score too
        while (System.nanoTime() < deadline && (count() < 7 || jdbc.sql(
                "SELECT COUNT(*) FROM transactions WHERE to_account_id = 7 AND status = 'COMPLETED' AND risk_score IS NULL")
                .query(Integer.class).single() > 0)) {
            Thread.sleep(50);
        }

        List<Long> flagged = jdbc.sql(
                "SELECT to_account_id FROM transactions WHERE risk_score >= 0.8 AND to_account_id <> 7")
                .query(Long.class).list();
        assertThat(flagged).containsExactly(6L); // M4, the fourth split
        assertThat(count()).isEqualTo(7);
    }
}
