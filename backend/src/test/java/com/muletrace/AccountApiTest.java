package com.muletrace;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.security.test.context.support.WithAnonymousUser;

class AccountApiTest extends BackendTest {

    @Test
    void accountsAreListedForTheBankPage() throws Exception {
        mvc.perform(get("/api/accounts")).andExpect(status().isOk())
                .andExpect(jsonPath("$[1].name").value("C"))
                .andExpect(jsonPath("$[1].heldAmount").value(0))
                .andExpect(jsonPath("$[1].status").value("ACTIVE"));
    }

    @Test
    @WithAnonymousUser
    void theListNeedsALogin() throws Exception {
        mvc.perform(get("/api/accounts")).andExpect(status().isUnauthorized());
    }
}
