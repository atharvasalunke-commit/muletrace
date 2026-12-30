package com.muletrace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

class UserBankTest extends BackendTest {

    @AfterEach
    void clear() {
        jdbc.sql("DELETE FROM user_banks").update();
    }

    private void add(String bank, String city) {
        jdbc.sql("INSERT INTO user_banks (username, bank, city) VALUES ('security', ?, ?)")
                .params(bank, city).update();
    }

    @Test
    void banksArePickedAtRandomAndSavedForThisUser() throws Exception {
        for (int i = 0; i < 20; i++) {
            mvc.perform(post("/api/me/banks/random")).andExpect(status().isOk());
            List<String> picked = jdbc.sql("SELECT bank FROM user_banks WHERE username = 'security'")
                    .query(String.class).list();
            assertThat(picked).hasSizeBetween(2, 4).doesNotHaveDuplicates().isSubsetOf("State Bank of India",
                    "HDFC Bank", "ICICI Bank", "Axis Bank", "Punjab National Bank");
        }
        assertThat(jdbc.sql("SELECT DISTINCT username FROM user_banks").query(String.class).single())
                .isEqualTo("security");
    }

    @Test
    void theStoryNeedsTwoBanksAndMovesTheMuleBetweenThem() throws Exception {
        add("HDFC Bank", "Pune");
        mvc.perform(get("/api/me/banks/story")).andExpect(status().isBadRequest());
        add("Axis Bank", "Delhi");

        for (String type : new String[] {"HOP", "SPLIT"}) {
            String body = mvc.perform(get("/api/me/banks/story?type=" + type)).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            String sample = JsonMapper.shared().readTree(body).get("sample").asString();
            mvc.perform(post("/api/analyze/banks").contentType(MediaType.APPLICATION_JSON)
                    .content(JsonMapper.shared().writeValueAsString(java.util.Map.of("csv", sample))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.alone[0].cases").value(0))
                    .andExpect(jsonPath("$.alone[1].cases").value(0))
                    .andExpect(jsonPath("$.together.cases.length()").value(1));
        }
    }

    private ResultActions check(String types) throws Exception {
        String body = mvc.perform(get("/api/me/banks/story?" + types)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String sample = JsonMapper.shared().readTree(body).get("sample").asString();
        return mvc.perform(post("/api/analyze/banks").contentType(MediaType.APPLICATION_JSON)
                .content(JsonMapper.shared().writeValueAsString(java.util.Map.of("csv", sample))))
                .andExpect(status().isOk());
    }

    @Test
    void severalStoriesAtOnceAreAllFoundAndASalaryDayIsNot() throws Exception {
        add("HDFC Bank", "Pune");
        add("Axis Bank", "Delhi");

        check("type=SALARY").andExpect(jsonPath("$.together.cases.length()").value(0));
        check("type=HOP&type=SPLIT&type=SALARY").andExpect(jsonPath("$.together.cases.length()").value(2));
        check("type=SPREAD&type=CHAIN&type=HOP&type=SPLIT&type=SALARY")
                .andExpect(jsonPath("$.together.cases.length()").value(4))
                // these two happen inside one bank, so that bank catches its own
                .andExpect(jsonPath("$.alone[0].cases").value(1))
                .andExpect(jsonPath("$.alone[1].cases").value(1));
    }

    @Test
    void sixBanksStillGiveValidTimes() throws Exception {
        for (String bank : new String[] {"HDFC Bank", "Axis Bank", "ICICI Bank", "Yes Bank", "Canara Bank",
                "Indian Bank"}) {
            add(bank, "Pune");
        }
        check("type=HOP&type=SPLIT&type=SALARY").andExpect(jsonPath("$.together.cases.length()").value(2));
    }

    @Test
    @WithMockUser(username = "staff", roles = "STAFF")
    void anotherUsersBanksAreNeitherShownNorChanged() throws Exception {
        add("Axis Bank", "Delhi");

        mvc.perform(get("/api/me/banks")).andExpect(jsonPath("$.chosen.length()").value(0));
        mvc.perform(post("/api/me/banks/random")).andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT bank FROM user_banks WHERE username = 'security'").query(String.class).list())
                .containsExactly("Axis Bank");
    }
}
