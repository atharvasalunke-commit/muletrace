package com.muletrace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

/** Real registration and real tokens, with no mock user. */
@WithAnonymousUser
class AuthTest extends BackendTest {

    private final String name = "u" + UUID.randomUUID().toString().substring(0, 8);

    private ResultActions send(String url, String json) throws Exception {
        return mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions register(String username, String password, String role) throws Exception {
        return send("/api/auth/register", "{\"username\":\"%s\",\"password\":\"%s\",\"role\":\"%s\"}"
                .formatted(username, password, role));
    }

    private String token(String role) throws Exception {
        register(name, "password123", role).andExpect(status().isCreated());
        String body = send("/api/auth/login", "{\"username\":\"%s\",\"password\":\"password123\"}"
                .formatted(name))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonMapper.shared().readTree(body).get("token").asString();
    }

    @Test
    void aRegisteredUserGetsATokenAndTheirOwnDashboard() throws Exception {
        String token = token("STAFF");

        mvc.perform(get("/api/me/dashboard").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.username").value(name))
                .andExpect(jsonPath("$.role").value("STAFF"));
        mvc.perform(get("/api/cases").cookie(new Cookie("mt_token", token))).andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT COUNT(*) FROM dashboards WHERE username = ?").param(name)
                .query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void theRoleInTheTokenIsEnforced() throws Exception {
        String staff = token("STAFF");
        mvc.perform(put("/api/mode").header("Authorization", "Bearer " + staff)
                .contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"SHADOW\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void aSecurityOfficerWhoRegisteredCanChangeSettings() throws Exception {
        String security = token("SECURITY");
        mvc.perform(put("/api/mode").header("Authorization", "Bearer " + security)
                .contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"SHADOW\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void savingADashboardCannotChangeTheRole() throws Exception {
        String token = token("STAFF");
        mvc.perform(put("/api/me/dashboard").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"Mine\",\"widgets\":[\"SUMMARY\"],\"role\":\"SECURITY\"}"));
        mvc.perform(put("/api/me/dashboard").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"Mine\",\"widgets\":[\"MY_RELEASES\"]}"))
                .andExpect(status().isBadRequest());

        assertThat(jdbc.sql("SELECT role FROM users WHERE username = ?").param(name)
                .query(String.class).single()).isEqualTo("STAFF");
    }

    @Test
    void badRegistrationsAndLoginsAreRefused() throws Exception {
        register(name, "password123", "STAFF").andExpect(status().isCreated());
        register(name, "password123", "SECURITY").andExpect(status().isConflict());
        register("security", "password123", "SECURITY").andExpect(status().isConflict());
        register(name + "x", "short", "STAFF").andExpect(status().isBadRequest());
        register(name + "y", "password123", "ADMIN").andExpect(status().isBadRequest());
        send("/api/auth/login", "{\"username\":\"%s\",\"password\":\"wrong-one\"}".formatted(name))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aChangedTokenIsRefusedButDoesNotBlockTheLoginPage() throws Exception {
        String token = token("STAFF");
        String changed = token.substring(0, token.length() - 4) + "AAAA";

        mvc.perform(get("/api/cases").header("Authorization", "Bearer " + changed))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/login").cookie(new Cookie("mt_token", changed))).andExpect(status().isOk());
    }
}
