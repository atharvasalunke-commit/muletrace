package com.muletrace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.ResultActions;

class ControlsTest extends BackendTest {

    private ResultActions pay(long from, long to, int amount, String key) throws Exception {
        var request = post("/api/transfers").contentType(MediaType.APPLICATION_JSON).content(
                "{\"from\":%d,\"to\":%d,\"amount\":%d,\"type\":\"TRANSFER\"}".formatted(from, to, amount));
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return mvc.perform(request);
    }

    private void splitToFourMules() throws Exception {
        pay(1, 2, 50000, null);
        for (long mule = 3; mule <= 6; mule++) {
            pay(2, mule, 8000, null);
        }
    }

    private ResultActions setMode(String mode) throws Exception {
        return mvc.perform(put("/api/mode").contentType(MediaType.APPLICATION_JSON)
                .content("{\"mode\":\"" + mode + "\"}"));
    }

    private int count(String sql) {
        return jdbc.sql(sql).query(Integer.class).single();
    }

    private BigDecimal balance(long account) {
        return jdbc.sql("SELECT balance FROM accounts WHERE id = ?").param(account).query(BigDecimal.class).single();
    }

    @Test
    void theSameKeyPaysOnlyOnce() throws Exception {
        pay(8, 9, 500, "abc").andExpect(status().isOk());
        pay(8, 9, 500, "abc").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));

        assertThat(count("SELECT COUNT(*) FROM transactions")).isEqualTo(1);
        assertThat(balance(8)).isEqualByComparingTo("59500");
        pay(8, 9, 600, "abc").andExpect(status().isConflict());
    }

    @Test
    void shadowModeLogsButHoldsNothing() throws Exception {
        setMode("SHADOW").andExpect(status().isOk());
        // the demo: M1 withdraws its 8000 before the fourth split
        pay(1, 2, 50000, null);
        for (long mule = 3; mule <= 5; mule++) {
            pay(2, mule, 8000, null);
        }
        mvc.perform(post("/api/transfers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"from\":3,\"to\":null,\"amount\":8000,\"type\":\"WITHDRAWAL\"}"));
        pay(2, 6, 8000, null);

        assertThat(count("SELECT COUNT(*) FROM fraud_cases")).isZero();
        assertThat(count("SELECT COUNT(*) FROM accounts WHERE held_amount > 0 OR status = 'FROZEN'")).isZero();
        assertThat(jdbc.sql("SELECT detail FROM audit_log WHERE action = 'SHADOW_ALERT' ORDER BY id DESC LIMIT 1")
                .query(String.class).single()).contains("would freeze account 2 and hold 42000");
    }

    @Test
    void shadowModeShowsWhatWouldBeHeld() throws Exception {
        mvc.perform(get("/api/shadow")).andExpect(jsonPath("$.length()").value(0));
        setMode("SHADOW");
        splitToFourMules();
        pay(2, 7, 8000, null).andExpect(jsonPath("$.status").value("COMPLETED"));

        mvc.perform(get("/api/shadow"))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].suspectName").value("C"))
                .andExpect(jsonPath("$[0].sourceAmount").value(50000.0))
                .andExpect(jsonPath("$[0].wouldHold").value(50000.0))
                .andExpect(jsonPath("$[0].sentAfterAlert").value(8000.0))
                .andExpect(jsonPath("$[0].reasons.length()").value(2))
                .andExpect(jsonPath("$[0].accounts[0].role").value("VICTIM"))
                .andExpect(jsonPath("$[0].accounts[0].wouldHold").value(0))
                .andExpect(jsonPath("$[0].accounts[1].name").value("C"))
                .andExpect(jsonPath("$[0].accounts[1].wouldHold").value(18000.0));
        assertThat(count("SELECT COUNT(*) FROM accounts WHERE held_amount > 0 OR status = 'FROZEN'")).isZero();

        // once Auto hold opens the real case, the alert is not shown twice
        setMode("AUTO_HOLD");
        pay(2, 8, 1000, null);
        mvc.perform(get("/api/cases")).andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/api/shadow")).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void aCaseFromAutoHoldIsNotAShadowAlert() throws Exception {
        splitToFourMules();
        mvc.perform(get("/api/shadow")).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void oneActionDismissesAFalseAlarm() throws Exception {
        splitToFourMules();
        long caseId = jdbc.sql("SELECT MAX(id) FROM fraud_cases").query(Long.class).single();

        mvc.perform(post("/api/cases/{id}/dismiss", caseId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"));

        assertThat(count("SELECT COUNT(*) FROM accounts WHERE held_amount > 0 OR status = 'FROZEN'")).isZero();
        pay(2, 7, 1000, null).andExpect(jsonPath("$.status").value("COMPLETED"));
        assertThat(count("SELECT COUNT(*) FROM accounts WHERE status = 'FROZEN'")).isZero();
    }

    @Test
    @WithMockUser(username = "staff", roles = "STAFF")
    void staffCannotChangeTheModeOrDismiss() throws Exception {
        setMode("SHADOW").andExpect(status().isForbidden());
        mvc.perform(post("/api/cases/1/dismiss")).andExpect(status().isForbidden());
    }
}
