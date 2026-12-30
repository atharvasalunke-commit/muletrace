package com.muletrace;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** Needs Redis. */
class CounterTest extends BackendTest {

    private void pay(long from, long to) throws Exception {
        mvc.perform(post("/api/transfers").contentType(MediaType.APPLICATION_JSON).content(
                "{\"from\":%d,\"to\":%d,\"amount\":100,\"type\":\"TRANSFER\"}".formatted(from, to)))
                .andExpect(status().isOk());
    }

    @Test
    void transfersAreCountedAndResetClearsThem() throws Exception {
        pay(8, 9);
        pay(8, 9);
        pay(8, 10);

        mvc.perform(get("/api/counters"))
                .andExpect(jsonPath("$.redis").value("UP"))
                .andExpect(jsonPath("$.accounts[0].name").value("Asha"))
                .andExpect(jsonPath("$.accounts[0].transfersOut").value(3))
                .andExpect(jsonPath("$.accounts[0].receivers").value(2));

        mvc.perform(post("/api/simulator/reset")).andExpect(status().isOk());
        mvc.perform(get("/api/counters")).andExpect(jsonPath("$.accounts").isEmpty());
    }
}
