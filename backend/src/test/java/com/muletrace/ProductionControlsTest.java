package com.muletrace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ProductionControlsTest extends BackendTest {

    private final JsonMapper json = JsonMapper.shared();

    private void pay(long from, long to, int amount) throws Exception {
        mvc.perform(post("/api/transfers")
                        .with(httpBasic("maker", "maker-demo"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"from\":%d,\"to\":%d,\"amount\":%d,\"type\":\"TRANSFER\"}"
                                .formatted(from, to, amount)))
                .andExpect(status().isOk());
    }

    private void splitToFourMules() throws Exception {
        pay(1, 2, 50000);
        for (long mule = 3; mule <= 6; mule++) {
            pay(2, mule, 8000);
        }
    }

    private JsonNode firstCase() throws Exception {
        String raw = mvc.perform(get("/api/cases").with(httpBasic("viewer", "viewer-demo")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(raw).get(0);
    }

    @Test
    void rbacEnforcesAuthenticationAndRoleBoundaries() throws Exception {
        mvc.perform(get("/api/cases").with(anonymous()))
                .andExpect(status().isUnauthorized());

        mvc.perform(get("/api/cases").with(httpBasic("viewer", "viewer-demo")))
                .andExpect(status().isOk());

        mvc.perform(post("/api/simulator/start").with(httpBasic("viewer", "viewer-demo")))
                .andExpect(status().isForbidden());

        mvc.perform(put("/api/settings/rollout-mode")
                        .with(httpBasic("maker", "maker-demo"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"SHADOW\"}"))
                .andExpect(status().isForbidden());

        mvc.perform(put("/api/settings/rollout-mode")
                        .with(httpBasic("checker", "checker-demo"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"SHADOW\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("SHADOW"));
    }

    @Test
    void idempotencyKeyPreventsDoubleSpend() throws Exception {
        String payload = "{\"from\":8,\"to\":9,\"amount\":1000,\"type\":\"TRANSFER\"}";
        String first = mvc.perform(post("/api/transfers")
                        .with(httpBasic("maker", "maker-demo"))
                        .header("Idempotency-Key", "demo-key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String second = mvc.perform(post("/api/transfers")
                        .with(httpBasic("maker", "maker-demo"))
                        .header("Idempotency-Key", "demo-key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(json.readTree(second).get("id").asLong()).isEqualTo(json.readTree(first).get("id").asLong());
        assertThat(jdbc.sql("SELECT balance FROM accounts WHERE id = 8").query(BigDecimal.class).single())
                .isEqualByComparingTo("59000");
    }

    @Test
    void allowlistedEmployerIsNotFlaggedOnSalaryDay() throws Exception {
        mvc.perform(post("/api/allowlist")
                        .with(httpBasic("maker", "maker-demo"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":20,\"reason\":\"Verified payroll\"}"))
                .andExpect(status().isOk());

        pay(21, 20, 100000);
        for (long staff = 22; staff <= 30; staff++) {
            pay(20, staff, 8000);
        }

        mvc.perform(get("/api/cases").with(httpBasic("viewer", "viewer-demo")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
        assertThat(jdbc.sql("SELECT status FROM accounts WHERE id = 20").query(String.class).single())
                .isEqualTo("ACTIVE");

        mvc.perform(delete("/api/allowlist/20").with(httpBasic("checker", "checker-demo")))
                .andExpect(status().isOk());
    }

    @Test
    void shadowModeLogsAlertWithoutFreezingAndCopilotWaitsForApproval() throws Exception {
        mvc.perform(put("/api/settings/rollout-mode")
                        .with(httpBasic("checker", "checker-demo"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"SHADOW\"}"))
                .andExpect(status().isOk());

        splitToFourMules();
        JsonNode shadow = firstCase();
        assertThat(shadow.get("status").asString()).isEqualTo("SHADOW_ALERT");
        assertThat(shadow.get("heldAmount").decimalValue()).isEqualByComparingTo("0");
        assertThat(jdbc.sql("SELECT status FROM accounts WHERE id = 2").query(String.class).single())
                .isEqualTo("ACTIVE");

        simulator.reset();
        mvc.perform(put("/api/settings/rollout-mode")
                        .with(httpBasic("checker", "checker-demo"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"COPILOT\"}"))
                .andExpect(status().isOk());

        splitToFourMules();
        JsonNode pending = firstCase();
        long caseId = pending.get("id").asLong();
        assertThat(pending.get("status").asString()).isEqualTo("PENDING_APPROVAL");
        assertThat(pending.get("heldAmount").decimalValue()).isEqualByComparingTo("0");

        mvc.perform(post("/api/cases/{id}/approve-hold", caseId)
                        .with(httpBasic("maker", "maker-demo")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OPEN"));
        assertThat(jdbc.sql("SELECT status FROM accounts WHERE id = 2").query(String.class).single())
                .isEqualTo("FROZEN");
    }

    @Test
    void makerCheckerRequiresTwoDifferentOfficersAndAuditLogIsImmutable() throws Exception {
        splitToFourMules();
        long caseId = firstCase().get("id").asLong();

        // Maker submits request
        String reqRaw = mvc.perform(post("/api/cases/{id}/release-requests", caseId)
                        .with(httpBasic("maker", "maker-demo"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":4,\"reason\":\"Verified legit merchant\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        long reqId = json.readTree(reqRaw).get("id").asLong();

        // Maker cannot approve their own request
        mvc.perform(post("/api/cases/{id}/release-requests/{reqId}/approve", caseId, reqId)
                        .with(httpBasic("maker", "maker-demo")))
                .andExpect(status().isForbidden());

        // Same-actor admin test: submit as admin, self-approval blocked with 400
        String adminReqRaw = mvc.perform(post("/api/cases/{id}/release-requests", caseId)
                        .with(httpBasic("admin", "admin-demo"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":5,\"reason\":\"Admin test\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        long adminReqId = json.readTree(adminReqRaw).get("id").asLong();
        mvc.perform(post("/api/cases/{id}/release-requests/{reqId}/approve", caseId, adminReqId)
                        .with(httpBasic("admin", "admin-demo")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Maker cannot approve their own release request"));

        // Different Checker approves Maker's request
        mvc.perform(post("/api/cases/{id}/release-requests/{reqId}/approve", caseId, reqId)
                        .with(httpBasic("checker", "checker-demo")))
                .andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT held_amount FROM accounts WHERE id = 4").query(BigDecimal.class).single())
                .isEqualByComparingTo("0");

        // Immutable audit trail blocks UPDATE and DELETE at MySQL trigger level
        assertThat(jdbc.sql("SELECT COUNT(*) FROM audit_logs").query(Long.class).single()).isPositive();
        assertThatThrownBy(() -> jdbc.sql("UPDATE audit_logs SET details = 'tampered' WHERE id = 1").update())
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM audit_logs WHERE id = 1").update())
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void systemStatusAndRedisMetricsRespond() throws Exception {
        pay(8, 9, 250);
        mvc.perform(get("/api/system/status").with(httpBasic("viewer", "viewer-demo")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rolloutMode").value("AUTO_HOLD"))
                .andExpect(jsonPath("$.redisStatus").value("UP"));

        mvc.perform(get("/api/accounts/8/redis-metrics").with(httpBasic("viewer", "viewer-demo")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void selfSignupAllowsViewerOrMakerAndBlocksPrivilegedRoles() throws Exception {
        mvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"bad.admin\",\"password\":\"secret12\",\"role\":\"ADMIN\"}"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"bad.checker\",\"password\":\"secret12\",\"role\":\"CHECKER\"}"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"new.maker\",\"password\":\"secret12\",\"role\":\"MAKER\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value("new.maker"))
                .andExpect(jsonPath("$.roles[0]").value("ROLE_MAKER"));

        mvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"new.maker\",\"password\":\"secret12\",\"role\":\"VIEWER\"}"))
                .andExpect(status().isConflict());

        mvc.perform(get("/api/auth/me").with(httpBasic("new.maker", "secret12")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("new.maker"));

        mvc.perform(put("/api/settings/rollout-mode")
                        .with(httpBasic("new.maker", "secret12"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"SHADOW\"}"))
                .andExpect(status().isForbidden());

        assertThat(jdbc.sql("SELECT COUNT(*) FROM audit_logs WHERE event_type = 'USER_REGISTERED' AND actor = 'new.maker'")
                .query(Long.class).single()).isEqualTo(1L);
    }
}
