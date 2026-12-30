package com.muletrace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.File;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class CaseApiTest extends BackendTest {

    private final JsonMapper json = JsonMapper.shared();

    private void runScam() throws Exception {
        mvc.perform(post("/api/simulator/scam")).andExpect(status().isOk());
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (System.nanoTime() < deadline
                && jdbc.sql("SELECT COUNT(*) FROM transactions").query(Integer.class).single() < 7) {
            Thread.sleep(50);
        }
    }

    private JsonNode body(String url) throws Exception {
        return json.readTree(mvc.perform(get(url)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private void pay(long from, long to, int amount, String expected) throws Exception {
        mvc.perform(post("/api/transfers").contentType(MediaType.APPLICATION_JSON).content(
                "{\"from\":%d,\"to\":%d,\"amount\":%d,\"type\":\"TRANSFER\"}".formatted(from, to, amount)))
                .andExpect(jsonPath("$.status").value(expected));
    }

    @Test
    void scamEndsWith42000HeldAndM5Blocked() throws Exception {
        runScam();

        JsonNode cases = body("/api/cases");
        assertThat(cases.size()).isEqualTo(1);
        JsonNode c = body("/api/cases/" + cases.get(0).get("id").asLong());

        assertThat(c.get("sourceAmount").decimalValue()).isEqualByComparingTo("50000");
        assertThat(c.get("heldAmount").decimalValue()).isEqualByComparingTo("42000");
        assertThat(c.get("withdrawnAmount").decimalValue()).isEqualByComparingTo("8000");
        assertThat(jdbc.sql("SELECT status FROM transactions WHERE to_account_id = 7").query(String.class).single())
                .isEqualTo("BLOCKED");

        // same accounts, roles, holds and money movements as the agreed sample
        JsonNode sample = json.readTree(new File("../contracts/case-response.json"));
        assertThat(c.propertyNames()).containsExactlyElementsOf(sample.propertyNames());
        assertThat(accounts(c)).containsExactlyElementsOf(accounts(sample));
        assertThat(moves(c)).containsExactlyElementsOf(moves(sample));
    }

    private static List<String> accounts(JsonNode c) {
        List<String> rows = new ArrayList<>();
        c.get("accounts").forEach(a -> rows.add(a.get("id").asLong() + " " + a.get("name").asString() + " "
                + a.get("role").asString() + " " + a.get("status").asString() + " "
                + a.get("heldAmount").decimalValue().intValue()));
        return rows;
    }

    private static List<String> moves(JsonNode c) {
        List<String> rows = new ArrayList<>();
        c.get("transfers").forEach(t -> rows.add(t.get("from").asLong() + " " + t.get("to").asString("-") + " "
                + t.get("amount").decimalValue().intValue() + " " + t.get("type").asString()));
        return rows;
    }

    @Test
    void aMuleCanSpendItsOwnMoneyButNotTheHeldMoney() throws Exception {
        runScam();

        pay(4, 8, 5001, "BLOCKED");
        pay(4, 8, 5000, "COMPLETED"); // M2 had 5000 of its own
        pay(1, 2, 1000, "COMPLETED"); // more scam money reaches the frozen suspect

        JsonNode c = body("/api/cases/" + body("/api/cases").get(0).get("id").asLong());
        assertThat(c.get("heldAmount").decimalValue()).isEqualByComparingTo("43000");
        assertThat(jdbc.sql("SELECT held_amount FROM accounts WHERE id = 4").query(BigDecimal.class).single())
                .isEqualByComparingTo("8000");
        assertThat(jdbc.sql("SELECT held_amount FROM accounts WHERE id = 8").query(BigDecimal.class).single())
                .isEqualByComparingTo("0");
    }

    @Test
    void noCasesBeforeTheScamAndUnknownCaseIs404() throws Exception {
        assertThat(body("/api/cases").size()).isZero();
        mvc.perform(get("/api/cases/999")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("Unknown case: 999"));
    }
}
