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
        assertThat(jdbc.sql("SELECT COUNT(*) FROM accounts WHERE id BETWEEN 1000 AND 9999").query(Integer.class).single())
                .isZero();
    }

    @Test
    void movesOfOneBankKeepTheContractShape() throws Exception {
        mvc.perform(post("/api/analyze").contentType(MediaType.APPLICATION_JSON)
                .content(JsonMapper.shared().writeValueAsString(Map.of("csv",
                        "V,R,50000\nR,A,9000\nR,B,9000\nR,C,9000\nA,CASH,500\nR,D,9000"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cases[0].moves[0].length()").value(3))
                .andExpect(jsonPath("$.cases[0].moves[0].from").value("V"))
                .andExpect(jsonPath("$.cases[0].moves[?(@.from == 'A')].length()").value(3));
    }

    @Test
    void theResultsHaveTheirOwnPage() throws Exception {
        mvc.perform(get("/results")).andExpect(status().isOk());
    }

    @Test
    void ordinaryPaymentsRaiseNothing() throws Exception {
        analyze("Asha,Ravi,500\nRavi,Meena,200").andExpect(jsonPath("$.cases.length()").value(0));
    }

    private ResultActions banks(String mumbai, String pune) throws Exception {
        return mvc.perform(post("/api/analyze/banks").contentType(MediaType.APPLICATION_JSON)
                .content(JsonMapper.shared().writeValueAsString(
                        Map.of("csv", "for Mumbai:\n" + mumbai + "\nfor Pune:\n" + pune))));
    }

    @Test
    void aSuspectSplitAcrossTwoBanksIsOnlyFoundTogether() throws Exception {
        banks("""
                from,to,amount,time
                Victim,C,50000,09:00
                C,M1,10000,10:00
                C,M3,10000,12:00
                """, """
                from,to,amount,time
                C,M2,10000,11:00
                C,M4,10000,13:00
                M1,CASH,5000,12:30
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alone[0].cases").value(0))
                .andExpect(jsonPath("$.alone[1].cases").value(0))
                .andExpect(jsonPath("$.together.cases[0].suspect").value("C"))
                .andExpect(jsonPath("$.together.cases[0].held").value(45000))
                .andExpect(jsonPath("$.together.cases[0].lost").value(5000))
                .andExpect(jsonPath("$.shared.length()").value(2))
                .andExpect(jsonPath("$.shared[0].name").value("C"))
                .andExpect(jsonPath("$.shared[0].role").value("SUSPECT"));

        assertThat(jdbc.sql("SELECT COUNT(*) FROM transactions").query(Integer.class).single()).isZero();
    }

    @Test
    void aMuleMovingToTheirOwnAccountElsewhereIsStoppedBeforeTheCashOut() throws Exception {
        banks("""
                from,to,amount,time
                Victim,R,50000,09:00
                R,CASH,4000,09:10
                R,R@Pune,46000,09:20
                """, """
                from,to,amount,time
                R,CASH,46000,10:30
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alone[0].cases").value(0))
                .andExpect(jsonPath("$.alone[1].cases").value(0))
                .andExpect(jsonPath("$.together.cases[0].suspect").value("R"))
                .andExpect(jsonPath("$.together.cases[0].held").value(46000))
                .andExpect(jsonPath("$.together.cases[0].lost").value(4000))
                .andExpect(jsonPath("$.together.blocked").value(1))
                .andExpect(jsonPath("$.path[0].toBank").value("Pune"))
                .andExpect(jsonPath("$.path[1].stopped").value(true))
                // each account is on the graph: paid at Mumbai, moved to Pune, cash refused there
                .andExpect(jsonPath("$.together.cases[0].moves.length()").value(4))
                .andExpect(jsonPath("$.together.cases[0].moves[0].toBank").value("Mumbai"))
                .andExpect(jsonPath("$.together.cases[0].moves[2].from").value("R"))
                .andExpect(jsonPath("$.together.cases[0].moves[2].to").value("R"))
                .andExpect(jsonPath("$.together.cases[0].moves[2].bank").value("Mumbai"))
                .andExpect(jsonPath("$.together.cases[0].moves[2].toBank").value("Pune"))
                .andExpect(jsonPath("$.together.cases[0].moves[2].blocked").value(false))
                .andExpect(jsonPath("$.together.cases[0].moves[3].bank").value("Pune"))
                .andExpect(jsonPath("$.together.cases[0].moves[3].blocked").value(true))
                .andExpect(jsonPath("$.csv").doesNotExist());
    }

    @Test
    void aSlowOrSmallMoveBetweenOwnAccountsIsLeftAlone() throws Exception {
        // hours later
        banks("Boss,R,50000,09:00\nR,R@Pune,46000,15:00", "A,B,10,10:00")
                .andExpect(jsonPath("$.together.cases.length()").value(0));
        // only a part of it
        banks("Boss,R,50000,09:00\nR,R@Pune,20000,09:20", "A,B,10,10:00")
                .andExpect(jsonPath("$.together.cases.length()").value(0));
    }

    @Test
    void headingsMayBeDecoratedByTheAiTool() throws Exception {
        mvc.perform(post("/api/analyze/banks").contentType(MediaType.APPLICATION_JSON)
                .content(JsonMapper.shared().writeValueAsString(Map.of("csv", """
                        Here is your data
                        ```csv
                        **For Mumbai:**
                        from,to,amount,time
                        A,B,500,09:00
                        ## Pune
                        B,C,200,10:00
                        ```
                        """))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alone.length()").value(2))
                .andExpect(jsonPath("$.alone[0].bank").value("Mumbai"))
                .andExpect(jsonPath("$.alone[1].bank").value("Pune"))
                .andExpect(jsonPath("$.shared[0].name").value("B"));
    }

    @Test
    void aFileWithoutTwoBankSectionsIsRefused() throws Exception {
        for (String csv : new String[] {"A,B,500,09:00", "for Pune:\nA,B,500,09:00"}) {
            mvc.perform(post("/api/analyze/banks").contentType(MediaType.APPLICATION_JSON)
                    .content(JsonMapper.shared().writeValueAsString(Map.of("csv", csv))))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void bankFilesNeedATimeOnEveryLine() throws Exception {
        banks("A,B,500,09:00", "B,C,100").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Pune line 1: needs a time such as 14:05"));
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
