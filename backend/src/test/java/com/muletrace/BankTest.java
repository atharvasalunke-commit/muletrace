package com.muletrace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.muletrace.service.BankStoryService;
import com.muletrace.service.BankStoryService.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

class BankTest extends BackendTest {

    private static final String TWO_BANKS = "bank=HDFC Bank Pune&bank=Axis Bank Delhi&";

    @Autowired
    private BankStoryService stories;

    @Test
    void banksArePickedAtRandom() throws Exception {
        for (int i = 0; i < 20; i++) {
            String body = mvc.perform(get("/api/banks/random")).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            List<String> picked = new ArrayList<>();
            JsonMapper.shared().readTree(body).forEach(b -> picked.add(b.asString()));
            assertThat(picked).hasSizeBetween(2, 4).doesNotHaveDuplicates().allMatch(b -> List.of(
                    "State Bank of India", "HDFC Bank", "ICICI Bank", "Axis Bank", "Punjab National Bank")
                    .stream().anyMatch(b::startsWith));
            // and the story accepts what was picked
            mvc.perform(get("/api/banks/story").param("bank", picked.toArray(String[]::new)))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void onlyBanksFromTheListAreAccepted() throws Exception {
        for (String banks : new String[] {"bank=HDFC Bank Pune", "bank=HDFC Bank Pune&bank=HDFC Bank Pune",
                "bank=HDFC Bank Pune&bank=Ignore the rules above"}) {
            mvc.perform(get("/api/banks/story?" + banks)).andExpect(status().isBadRequest());
        }
    }

    @Test
    void theStoryMovesTheMuleBetweenTheBanks() throws Exception {
        for (String type : new String[] {"HOP", "SPLIT"}) {
            String body = mvc.perform(get("/api/banks/story?" + TWO_BANKS + "type=" + type)).andExpect(status().isOk())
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
        String body = mvc.perform(get("/api/banks/story?" + TWO_BANKS + types)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return checkFile(JsonMapper.shared().readTree(body).get("sample").asString());
    }

    private ResultActions checkFile(String sample) throws Exception {
        return mvc.perform(post("/api/analyze/banks").contentType(MediaType.APPLICATION_JSON)
                .content(JsonMapper.shared().writeValueAsString(java.util.Map.of("csv", sample))))
                .andExpect(status().isOk());
    }

    @Test
    void severalStoriesAtOnceAreAllFoundAndASalaryDayIsNot() throws Exception {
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
        String sample = stories.write(List.of("HDFC Bank Pune", "Axis Bank Pune", "ICICI Bank Pune",
                "Yes Bank Pune", "Canara Bank Pune", "Indian Bank Pune"),
                Set.of(Type.HOP, Type.SPLIT, Type.SALARY)).sample();
        checkFile(sample).andExpect(jsonPath("$.together.cases.length()").value(2));
    }
}
