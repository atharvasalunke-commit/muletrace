package com.muletrace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/** One test for each hole found on 31 Dec. Needs Redis. */
class SecurityHolesTest extends BackendTest {

    private static MockHttpServletRequestBuilder json(String url, String body) {
        return post(url).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private ResultActions login(String name, String password) throws Exception {
        return mvc.perform(json("/api/auth/login",
                "{\"username\":\"%s\",\"password\":\"%s\"}".formatted(name, password)));
    }

    @Test
    void anotherWebsiteCannotChangeAnything() throws Exception {
        String pay = "{\"from\":8,\"to\":9,\"amount\":100,\"type\":\"TRANSFER\"}";
        for (String site : new String[] {"cross-site", "same-site"}) {
            mvc.perform(json("/api/transfers", pay).header("Sec-Fetch-Site", site))
                    .andExpect(status().isForbidden());
            mvc.perform(get("/logout").header("Sec-Fetch-Site", site)).andExpect(status().isForbidden());
        }
        for (String origin : new String[] {"https://evil.example", "http://localhost:3000", "null", "::"}) {
            mvc.perform(json("/api/transfers", pay).header("Host", "localhost:8080").header("Origin", origin))
                    .andExpect(status().isForbidden());
        }
        assertThat(jdbc.sql("SELECT COUNT(*) FROM transactions").query(Integer.class).single()).isZero();

        mvc.perform(json("/api/transfers", pay).header("Sec-Fetch-Site", "same-origin")).andExpect(status().isOk());
        mvc.perform(json("/api/transfers", pay).header("Host", "localhost:8080")
                .header("Origin", "http://localhost:8080")).andExpect(status().isOk());
    }

    @Test
    @WithAnonymousUser
    void aCopiedTokenStopsWorkingAfterLogout() throws Exception {
        String body = login("staff", "test-staff").andReturn().getResponse().getContentAsString();
        String token = JsonMapper.shared().readTree(body).get("token").asString();
        String other = JsonMapper.shared().readTree(login("staff", "test-staff").andReturn().getResponse()
                .getContentAsString()).get("token").asString();
        mvc.perform(get("/api/cases").header("Authorization", "Bearer " + token)).andExpect(status().isOk());

        mvc.perform(get("/logout").cookie(new Cookie("mt_token", token))).andExpect(status().isFound());

        mvc.perform(get("/api/cases").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/cases").cookie(new Cookie("mt_token", token))).andExpect(status().isUnauthorized());
        // the same user on another device stays logged in
        mvc.perform(get("/api/cases").header("Authorization", "Bearer " + other)).andExpect(status().isOk());
    }

    @Test
    @WithAnonymousUser
    void hugeRequestsAreRefusedBeforeLogin() throws Exception {
        login("staff", "x".repeat(1_000_001)).andExpect(status().is(413));
        mvc.perform(json("/api/auth/login", "{}").header("Transfer-Encoding", "chunked"))
                .andExpect(status().is(411));
    }

    @Test
    @WithAnonymousUser
    void oneComputerCannotTryManyUsernames() throws Exception {
        for (int i = 0; i < 50; i++) {
            login("nobody" + i, "guess").andExpect(status().isUnauthorized());
        }
        login("someone", "guess").andExpect(status().isTooManyRequests());
        mvc.perform(json("/api/auth/login", "{\"username\":\"staff\",\"password\":\"test-staff\"}")
                .with(r -> {
                    r.setRemoteAddr("10.0.0.9");
                    return r;
                })).andExpect(status().isOk());
    }

    @Test
    @WithAnonymousUser
    void oneComputerCannotMakeEndlessAccounts() throws Exception {
        // a taken name still counts, and leaves nothing behind
        String taken = "{\"username\":\"staff\",\"password\":\"password123\",\"role\":\"STAFF\"}";
        for (int i = 0; i < 20; i++) {
            mvc.perform(json("/api/auth/register", taken)).andExpect(status().isConflict());
        }
        mvc.perform(json("/api/auth/register", taken)).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value("Too many new accounts. Try again in 10 minutes"));
    }

    @Test
    void filesAreKeptByTheBrowserButDataIsNot() throws Exception {
        mvc.perform(get("/app.js")).andExpect(header().string("Cache-Control", "no-cache"))
                .andExpect(header().exists("Last-Modified"));
        mvc.perform(get("/api/cases")).andExpect(header().string("Cache-Control", containsString("no-store")));
        mvc.perform(get("/me")).andExpect(header().string("Cache-Control", containsString("no-store")));
    }

    @Test
    void pagesRunOnlyOurOwnScripts() throws Exception {
        mvc.perform(get("/login"))
                .andExpect(header().string("Content-Security-Policy", containsString("default-src 'none'")))
                .andExpect(header().string("Content-Security-Policy", containsString("'sha256-")))
                .andExpect(header().string("Content-Security-Policy", not(containsString("script-src 'unsafe"))))
                .andExpect(header().string("Referrer-Policy", "same-origin"));
        var files = new PathMatchingResourcePatternResolver();
        for (String where : new String[] {"classpath:pages/*.html", "classpath:static/*.html"}) {
            for (Resource page : files.getResources(where)) {
                String html = page.getContentAsString(StandardCharsets.UTF_8);
                // the policy would silently stop these
                assertThat(html).as(page.getFilename()).doesNotContainPattern("<[^>]+ on[a-z]+=\"");
                assertThat(html).as(page.getFilename())
                        .doesNotContainPattern("<script src=\"https:(?![^>]*integrity=)[^>]*>");
            }
        }
    }
}
