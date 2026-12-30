package com.muletrace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ScenarioTest extends BackendTest {

    private void send(long from, Long to, int amount, String expected) throws Exception {
        String type = to == null ? "WITHDRAWAL" : "TRANSFER";
        mvc.perform(post("/api/transfers").contentType(MediaType.APPLICATION_JSON).content(
                "{\"from\":%d,\"to\":%s,\"amount\":%d,\"type\":\"%s\"}".formatted(from, to, amount, type)))
                .andExpect(jsonPath("$.status").value(expected));
    }

    private JsonNode cases() throws Exception {
        return JsonMapper.shared().readTree(mvc.perform(get("/api/cases")).andReturn().getResponse()
                .getContentAsString());
    }

    private BigDecimal held(long account) {
        return jdbc.sql("SELECT held_amount FROM accounts WHERE id = ?").param(account)
                .query(BigDecimal.class).single();
    }

    private void totals(String source, String held, String withdrawn) throws Exception {
        JsonNode all = cases();
        assertThat(all.size()).isEqualTo(1);
        assertThat(all.get(0).get("sourceAmount").decimalValue()).isEqualByComparingTo(source);
        assertThat(all.get(0).get("heldAmount").decimalValue()).isEqualByComparingTo(held);
        assertThat(all.get(0).get("withdrawnAmount").decimalValue()).isEqualByComparingTo(withdrawn);
    }

    @Test
    void moneyIsFollowedAlongAChain() throws Exception {
        send(1, 2L, 50000, "COMPLETED");
        send(2, 3L, 20000, "COMPLETED");
        send(3, 4L, 18000, "COMPLETED");
        send(4, 5L, 15000, "COMPLETED");
        send(5, null, 5000, "COMPLETED");
        send(2, 6L, 5000, "COMPLETED");
        send(2, 7L, 5000, "COMPLETED");
        send(2, 8L, 5000, "COMPLETED");

        totals("50000", "45000", "5000");
        assertThat(held(3)).isEqualByComparingTo("2000");
        assertThat(held(4)).isEqualByComparingTo("3000");
        assertThat(held(5)).isEqualByComparingTo("10000");
    }

    /** A known limit: the rule looks for splitting, so a straight line of accounts is not caught. */
    @Test
    void aStraightChainWithoutSplittingIsNotFlagged() throws Exception {
        send(1, 2L, 50000, "COMPLETED");
        send(2, 3L, 50000, "COMPLETED");
        send(3, 4L, 50000, "COMPLETED");
        send(4, null, 50000, "COMPLETED");

        assertThat(cases().size()).isZero();
    }

    @Test
    void anEmployerPayingSalariesIsFlaggedAtTheEighth() throws Exception {
        send(21, 20L, 100000, "COMPLETED");
        for (long staff = 22; staff <= 28; staff++) {
            send(20, staff, 8000, "COMPLETED");
        }
        assertThat(cases().size()).isZero();

        send(20, 29L, 8000, "COMPLETED");
        send(20, 30L, 8000, "BLOCKED");
        send(20, 31L, 8000, "BLOCKED");

        totals("100000", "100000", "0");
        assertThat(held(20)).isEqualByComparingTo("36000"); // its own 10000 stays on the account
        assertThat(held(22)).isEqualByComparingTo("8000");
    }
}
