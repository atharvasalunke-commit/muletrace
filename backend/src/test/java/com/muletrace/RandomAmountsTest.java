package com.muletrace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.muletrace.service.Space;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "muletrace.simulator.random-amounts=true")
class RandomAmountsTest extends BackendTest {

    /** Runs the first scam and returns what was stolen and what was held. */
    private BigDecimal[] runScam() throws Exception {
        mvc.perform(post("/api/simulator/scam")).andExpect(status().isOk());
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (System.nanoTime() < deadline
                && jdbc.sql("SELECT COUNT(*) FROM transactions").query(Integer.class).single() < 7) {
            Thread.sleep(50);
        }
        Thread.sleep(500);
        Map<String, Object> row = jdbc.sql("""
                SELECT (SELECT amount FROM transactions WHERE from_account_id = 1) AS stolen,
                       (SELECT SUM(held_amount) FROM accounts) AS held
                """).query().singleRow();
        return new BigDecimal[] {(BigDecimal) row.get("stolen"), (BigDecimal) row.get("held")};
    }

    @Test
    void amountsChangeEveryRunButTheShareHeldDoesNot() throws Exception {
        BigDecimal[] first = runScam();
        simulator.reset(Space.SHARED);
        BigDecimal[] second = runScam();

        assertThat(second[0]).isNotEqualByComparingTo(first[0]);
        for (BigDecimal[] run : new BigDecimal[][] {first, second}) {
            // 42000 of every 50000 is still there, as in the design
            assertThat(run[1].multiply(BigDecimal.valueOf(50))).isEqualByComparingTo(run[0].multiply(BigDecimal.valueOf(42)));
        }
    }
}
