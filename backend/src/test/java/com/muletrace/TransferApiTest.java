package com.muletrace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

class TransferApiTest extends BackendTest {

    private ResultActions send(String json) throws Exception {
        return mvc.perform(post("/api/transfers").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private BigDecimal balance(long id) {
        return jdbc.sql("SELECT balance FROM accounts WHERE id = ?").param(id).query(BigDecimal.class).single();
    }

    @Test
    void transferMovesMoneyAndIsScored() throws Exception {
        send("{\"from\":8,\"to\":9,\"amount\":500,\"type\":\"TRANSFER\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.fromName").value("Asha"))
                .andExpect(jsonPath("$.riskScore").value(0.1));
        assertThat(balance(8)).isEqualByComparingTo("59500");
        assertThat(balance(9)).isEqualByComparingTo("45500");
    }

    @Test
    void transferWithoutEnoughMoneyIsSavedAsBlocked() throws Exception {
        send("{\"from\":2,\"to\":3,\"amount\":1,\"type\":\"TRANSFER\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("BLOCKED"))
                .andExpect(jsonPath("$.riskScore").isEmpty());
        assertThat(balance(3)).isEqualByComparingTo("0");
    }

    @Test
    void heldAndFrozenMoneyCannotBeSpent() throws Exception {
        jdbc.sql("UPDATE accounts SET held_amount = 5000 WHERE id = 4").update();
        jdbc.sql("UPDATE accounts SET status = 'FROZEN' WHERE id = 8").update();
        send("{\"from\":4,\"to\":9,\"amount\":1,\"type\":\"TRANSFER\"}")
                .andExpect(jsonPath("$.status").value("BLOCKED"));
        send("{\"from\":8,\"to\":null,\"amount\":1,\"type\":\"WITHDRAWAL\"}")
                .andExpect(jsonPath("$.status").value("BLOCKED"));
    }

    @Test
    void badInputIsRejected() throws Exception {
        send("{\"from\":99,\"to\":8,\"amount\":1,\"type\":\"TRANSFER\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Unknown account: 99"));
        send("{\"from\":8,\"to\":8,\"amount\":1,\"type\":\"TRANSFER\"}").andExpect(status().isBadRequest());
        send("{\"from\":8,\"to\":9,\"amount\":-5,\"type\":\"TRANSFER\"}").andExpect(status().isBadRequest());
        send("{\"from\":8,\"to\":9,\"amount\":5,\"type\":\"WITHDRAWAL\"}").andExpect(status().isBadRequest());
    }

    @Test
    void resetRestoresBalancesAndNeverReusesIds() throws Exception {
        send("{\"from\":8,\"to\":9,\"amount\":500,\"type\":\"TRANSFER\"}");
        long before = jdbc.sql("SELECT MAX(id) FROM transactions").query(Long.class).single();

        mvc.perform(post("/api/simulator/reset")).andExpect(jsonPath("$.status").value("RESET"));

        mvc.perform(get("/api/transactions")).andExpect(jsonPath("$").isEmpty());
        assertThat(balance(8)).isEqualByComparingTo("60000");
        send("{\"from\":8,\"to\":9,\"amount\":500,\"type\":\"TRANSFER\"}");
        assertThat(jdbc.sql("SELECT MAX(id) FROM transactions").query(Long.class).single()).isGreaterThan(before);
    }
}
