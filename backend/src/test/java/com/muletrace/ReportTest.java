package com.muletrace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import tools.jackson.databind.json.JsonMapper;

class ReportTest extends BackendTest {

    private void send(String url, String json) throws Exception {
        mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().isOk());
    }

    private void pay(long from, long to, int amount) throws Exception {
        send("/api/transfers",
                "{\"from\":%d,\"to\":%d,\"amount\":%d,\"type\":\"TRANSFER\"}".formatted(from, to, amount));
    }

    private String report(long caseId) throws Exception {
        String body = mvc.perform(post("/api/cases/{id}/report", caseId)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return JsonMapper.shared().readTree(body).get("report").asString();
    }

    @Test
    void theReportStatesTheCaseAndAnyRelease() throws Exception {
        pay(1, 2, 50000);
        for (long mule = 3; mule <= 6; mule++) {
            pay(2, mule, 8000);
        }
        long caseId = jdbc.sql("SELECT MAX(id) FROM fraud_cases").query(Long.class).single();

        assertThat(report(caseId)).contains("Scam money traced: \u20B950,000", "Held now: \u20B950,000",
                "C paid M4 \u20B98,000", "M2, mule: \u20B98,000 held", "All data is simulated")
                .doesNotContain("Released");

        send("/api/cases/" + caseId + "/release", "{\"accountId\":4}");

        assertThat(report(caseId)).contains("Held now: \u20B942,000", "M2, mule: \u20B98,000 released by security",
                "Released after review: \u20B98,000");
        assertThat(jdbc.sql("SELECT report FROM fraud_cases WHERE id = ?").param(caseId).query(String.class)
                .single()).contains("released by security");
    }

    @Test
    void anUnknownCaseIs404() throws Exception {
        mvc.perform(post("/api/cases/999/report")).andExpect(status().isNotFound());
    }
}
