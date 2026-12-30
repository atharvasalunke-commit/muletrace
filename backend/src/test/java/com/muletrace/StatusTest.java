package com.muletrace;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

class StatusTest extends BackendTest {

    /** Tests run with no model service. */
    @Test
    void statusReportsDatabaseRedisAndModel() throws Exception {
        mvc.perform(get("/api/status")).andExpect(status().isOk())
                .andExpect(jsonPath("$.database.accounts").value(44))
                .andExpect(jsonPath("$.redis.redis").value("UP"))
                .andExpect(jsonPath("$.model.up").value(false))
                .andExpect(jsonPath("$.model.scores").isEmpty());
    }
}
