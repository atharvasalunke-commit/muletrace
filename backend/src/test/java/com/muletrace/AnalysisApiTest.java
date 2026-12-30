package com.muletrace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

class AnalysisApiTest extends BackendTest {

    private ResultActions analyze(String csv) throws Exception {
        return mvc.perform(post("/api/analyze").contentType(MediaType.APPLICATION_JSON)
                .content(JsonMapper.shared().writeValueAsString(Map.of("csv", csv))));
    }

    @Test
    void theDemoAsAFileGivesTheSameResultAndSavesNothing() throws Exception {
        analyze("""
                ```csv
                from,to,amount
                Victim,C,50000
                C,M1,8000
                C,M2,8000
                C,M3,8000
                M1,CASH,8000
                C,M4,8000
                C,M5,8000
                ```
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.blocked").value(1))
                .andExpect(jsonPath("$.cases.length()").value(1))
                .andExpect(jsonPath("$.cases[0].suspect").value("C"))
                .andExpect(jsonPath("$.cases[0].held").value(42000))
                .andExpect(jsonPath("$.cases[0].lost").value(8000));

        assertThat(jdbc.sql("SELECT COUNT(*) FROM transactions").query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM fraud_cases").query(Integer.class).single()).isZero();
    }

    @Test
    void aLoadedFileShowsOnTheDashboardUntilReset() throws Exception {
        String csv = "Asha K,Ravi K,50000\nRavi K,N1,8000\nRavi K,N2,8000\nRavi K,N3,8000\n"
                + "N1,CASH,8000\nRavi K,N4,8000\nRavi K,N5,8000";
        mvc.perform(post("/api/analyze/load").contentType(MediaType.APPLICATION_JSON)
                .content(JsonMapper.shared().writeValueAsString(Map.of("csv", csv))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.payments").value(7));

        mvc.perform(get("/api/cases"))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].suspectName").value("Ravi K"))
                .andExpect(jsonPath("$[0].heldAmount").value(42000.0))
                .andExpect(jsonPath("$[0].withdrawnAmount").value(8000.0));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM transactions WHERE status = 'BLOCKED'")
                .query(Integer.class).single()).isEqualTo(1);

        mvc.perform(post("/api/simulator/reset")).andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT COUNT(*) FROM accounts WHERE id >= 1000").query(Integer.class).single())
                .isZero();
    }

    @Test
    void ordinaryPaymentsRaiseNothing() throws Exception {
        analyze("Asha,Ravi,500\nRavi,Meena,200").andExpect(jsonPath("$.cases.length()").value(0));
    }

    @Test
    void aBadLineIsNamed() throws Exception {
        analyze("from,to,amount\nAsha,Ravi,lots").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(
                        "Line 2: amount must be a positive number without commas or symbols"));
        analyze("Asha,Ravi,1e999999999").andExpect(status().isBadRequest());
        analyze("from,to,amount").andExpect(status().isBadRequest());
    }
}
