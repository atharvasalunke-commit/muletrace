package com.muletrace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.ResultActions;

class RoleTest extends BackendTest {

    private long openCase() throws Exception {
        pay(1, 2, 50000);
        for (long mule = 3; mule <= 6; mule++) {
            pay(2, mule, 8000);
        }
        return jdbc.sql("SELECT MAX(id) FROM fraud_cases").query(Long.class).single();
    }

    private void pay(long from, long to, int amount) throws Exception {
        mvc.perform(post("/api/transfers").contentType(MediaType.APPLICATION_JSON).content(
                "{\"from\":%d,\"to\":%d,\"amount\":%d,\"type\":\"TRANSFER\"}".formatted(from, to, amount)))
                .andExpect(status().isOk());
    }

    private ResultActions release(long caseId) throws Exception {
        return mvc.perform(post("/api/cases/{id}/release", caseId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"accountId\":4}"));
    }

    private BigDecimal heldOnM2() {
        return jdbc.sql("SELECT held_amount FROM accounts WHERE id = 4").query(BigDecimal.class).single();
    }

    @Test
    @WithAnonymousUser
    void nothingIsOpenWithoutLogin() throws Exception {
        mvc.perform(get("/api/cases")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/transactions")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/simulator/reset")).andExpect(status().isUnauthorized());
        // a browser is sent to the login page
        mvc.perform(get("/").accept(MediaType.TEXT_HTML)).andExpect(status().is3xxRedirection());
    }

    @Test
    @WithAnonymousUser
    void theRealPasswordsWorkAndWrongOnesDoNot() throws Exception {
        mvc.perform(get("/api/cases").with(httpBasic("staff", "test-staff"))).andExpect(status().isOk());
        mvc.perform(get("/api/cases").with(httpBasic("security", "test-security"))).andExpect(status().isOk());
        mvc.perform(get("/api/cases").with(httpBasic("staff", "test-security"))).andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser(username = "staff", roles = "STAFF")
    void staffCanSeeACaseButCannotReleaseIt() throws Exception {
        long caseId = openCase();

        mvc.perform(get("/api/cases/{id}", caseId)).andExpect(status().isOk());
        release(caseId).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("Only a security officer can release a hold"));

        assertThat(heldOnM2()).isEqualByComparingTo("8000");
    }

    @Test
    void aSecurityOfficerReleasesAndIsRecordedEvenAfterANewTrace() throws Exception {
        long caseId = openCase();
        release(caseId).andExpect(status().isOk());
        pay(1, 2, 1000); // the case is traced again

        assertThat(heldOnM2()).isEqualByComparingTo("0");
        assertThat(jdbc.sql("SELECT released_by FROM case_accounts WHERE account_id = 4")
                .query(String.class).single()).isEqualTo("security");
    }
}
