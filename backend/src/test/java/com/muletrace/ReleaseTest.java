package com.muletrace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import tools.jackson.databind.json.JsonMapper;

/** A released account is innocent: nothing that happens later may hold it again. */
class ReleaseTest extends BackendTest {

    private void pay(long from, long to, int amount, String expected) throws Exception {
        mvc.perform(post("/api/transfers").contentType(MediaType.APPLICATION_JSON).content(
                "{\"from\":%d,\"to\":%d,\"amount\":%d,\"type\":\"TRANSFER\"}".formatted(from, to, amount)))
                .andExpect(jsonPath("$.status").value(expected));
    }

    private long firstCase() throws Exception {
        return JsonMapper.shared().readTree(mvc.perform(get("/api/cases")).andReturn().getResponse()
                .getContentAsString()).get(0).get("id").asLong();
    }

    private void release(long caseId, long account) throws Exception {
        mvc.perform(post("/api/cases/{id}/release", caseId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"accountId\":" + account + "}")).andExpect(status().isOk());
    }

    private BigDecimal held(long account) {
        return jdbc.sql("SELECT held_amount FROM accounts WHERE id = ?").param(account)
                .query(BigDecimal.class).single();
    }

    private String state(long account) {
        return jdbc.sql("SELECT status FROM accounts WHERE id = ?").param(account).query(String.class).single();
    }

    private void splitToFourMules() throws Exception {
        pay(1, 2, 50000, "COMPLETED");
        for (long mule = 3; mule <= 6; mule++) {
            pay(2, mule, 8000, "COMPLETED");
        }
    }

    @Test
    void newMoneyToTheSuspectDoesNotHoldAReleasedMuleAgain() throws Exception {
        splitToFourMules();
        release(firstCase(), 4);
        assertThat(held(4)).isEqualByComparingTo("0");

        pay(1, 2, 1000, "COMPLETED");

        assertThat(held(4)).isEqualByComparingTo("0");
        assertThat(held(5)).isEqualByComparingTo("8000");
    }

    @Test
    void aReleasedEmployerIsNotFrozenAgainByTheNextSalary() throws Exception {
        pay(21, 20, 100000, "COMPLETED");
        for (long staff = 22; staff <= 29; staff++) {
            pay(20, staff, 8000, "COMPLETED");
        }
        long caseId = firstCase();
        release(caseId, 20);
        for (long staff = 22; staff <= 29; staff++) {
            release(caseId, staff);
        }

        pay(20, 30, 8000, "COMPLETED");
        pay(20, 31, 8000, "COMPLETED");

        assertThat(state(20)).isEqualTo("ACTIVE");
        assertThat(held(22)).isEqualByComparingTo("0");
    }

    @Test
    void releasingIsRefusedForAVictimOrAStranger() throws Exception {
        splitToFourMules();
        long caseId = firstCase();
        mvc.perform(post("/api/cases/{id}/release", caseId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"accountId\":1}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/cases/{id}/release", caseId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"accountId\":9}")).andExpect(status().isNotFound());
        mvc.perform(post("/api/cases/999/release").contentType(MediaType.APPLICATION_JSON)
                .content("{\"accountId\":4}")).andExpect(status().isNotFound());
    }
}
