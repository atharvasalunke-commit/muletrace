package com.muletrace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.ResultActions;

class AllowlistTest extends BackendTest {

    private ResultActions verify(long account) throws Exception {
        return mvc.perform(post("/api/allowlist").contentType(MediaType.APPLICATION_JSON)
                .content("{\"accountId\":%d,\"reason\":\"Registered employer\"}".formatted(account)));
    }

    private void pay(long from, long to, int amount) throws Exception {
        mvc.perform(post("/api/transfers").contentType(MediaType.APPLICATION_JSON).content(
                "{\"from\":%d,\"to\":%d,\"amount\":%d,\"type\":\"TRANSFER\"}".formatted(from, to, amount)))
                .andExpect(jsonPath("$.status").value("COMPLETED"));
    }

    private int cases() {
        return jdbc.sql("SELECT COUNT(*) FROM fraud_cases").query(Integer.class).single();
    }

    private int logged(String action) {
        return jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = ?").param(action)
                .query(Integer.class).single();
    }

    @Test
    void aVerifiedEmployerPaysEveryoneWithoutBeingFlagged() throws Exception {
        jdbc.sql("DELETE FROM audit_log").update();
        verify(20).andExpect(status().isOk()).andExpect(jsonPath("$[0].name").value("Employer"));

        pay(21, 20, 100000);
        for (long staff = 22; staff <= 31; staff++) {
            pay(20, staff, 8000);
        }

        assertThat(cases()).isZero();
        assertThat(logged("ALLOWLIST_ADD")).isEqualTo(1);
        assertThat(logged("ALLOWLIST_SKIP")).isEqualTo(3); // the 8th, 9th and 10th salary
    }

    @Test
    void aVerifiedAccountThatReceivesScamMoneyIsStillHeld() throws Exception {
        verify(4);
        pay(1, 2, 50000);
        for (long mule = 3; mule <= 6; mule++) {
            pay(2, mule, 8000);
        }

        assertThat(jdbc.sql("SELECT held_amount FROM accounts WHERE id = 4").query(BigDecimal.class).single())
                .isEqualByComparingTo("8000");
    }

    @Test
    void verifyingASuspectClosesItsCaseAndFreesTheMoney() throws Exception {
        pay(1, 2, 50000);
        for (long mule = 3; mule <= 6; mule++) {
            pay(2, mule, 8000);
        }
        verify(4); // a mule: scam money it received stays held
        mvc.perform(get("/api/cases")).andExpect(jsonPath("$[0].status").value("OPEN"))
                .andExpect(jsonPath("$[0].heldAmount").value(50000.0));

        verify(2); // the suspect
        mvc.perform(get("/api/cases")).andExpect(jsonPath("$[0].status").value("CLOSED"));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM accounts WHERE held_amount > 0 OR status = 'FROZEN'")
                .query(Integer.class).single()).isZero();
        pay(2, 7, 1000);
        assertThat(cases()).isEqualTo(1);
    }

    @Test
    void removingItMakesTheRuleApplyAgain() throws Exception {
        verify(20);
        mvc.perform(delete("/api/allowlist/20")).andExpect(status().isOk());
        mvc.perform(delete("/api/allowlist/20")).andExpect(status().isNotFound());

        pay(21, 20, 100000);
        for (long staff = 22; staff <= 29; staff++) {
            pay(20, staff, 8000);
        }

        assertThat(cases()).isEqualTo(1);
    }

    @Test
    @WithMockUser(username = "staff", roles = "STAFF")
    void staffCanReadButNotChangeTheList() throws Exception {
        verify(20).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("Only a security officer can change this"));
        mvc.perform(delete("/api/allowlist/20")).andExpect(status().isForbidden());
        mvc.perform(get("/api/allowlist")).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        mvc.perform(get("/api/audit")).andExpect(status().isOk());
        // the panel itself is for security officers only
        mvc.perform(get("/admin")).andExpect(redirectedUrl("/me"));
    }

    @Test
    void aSecurityOfficerCanOpenTheAdminPanel() throws Exception {
        mvc.perform(get("/admin")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML));
    }
}
