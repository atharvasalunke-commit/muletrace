package com.muletrace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.muletrace.service.LoginLimiter;
import com.muletrace.service.Space;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.test.web.servlet.ResultActions;

/** Needs Redis. */
@WithAnonymousUser
class LoginLimitTest extends BackendTest {

    private ResultActions login(String username, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"%s\",\"password\":\"%s\"}".formatted(username, password)));
    }

    private void wrong(int times) throws Exception {
        for (int i = 0; i < times; i++) {
            login("staff", "guess" + i).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void afterFiveWrongTriesEvenTheRightPasswordWaits() throws Exception {
        wrong(5);
        login("staff", "test-staff").andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value("Too many wrong passwords. Try again in 5 minutes"));
        // only that user
        login("security", "test-security").andExpect(status().isOk());

        assertThat(redis.getExpire("login:staff")).isBetween(1L, 300L);
        redis.delete("login:staff"); // what Redis does when the time is up
        login("staff", "test-staff").andExpect(status().isOk());
    }

    @Test
    void aRightPasswordStartsTheCountAgain() throws Exception {
        wrong(4);
        login("staff", "test-staff").andExpect(status().isOk());
        wrong(4);
        login("staff", "test-staff").andExpect(status().isOk());
    }

    @Test
    void theLimitCannotBeSkipped() throws Exception {
        // MySQL treats all of these as "staff"
        login("STAFF", "x").andExpect(status().isUnauthorized());
        login("Staff", "x").andExpect(status().isUnauthorized());
        login("st\u00e4ff", "test-staff").andExpect(status().isUnauthorized());
        for (int i = 0; i < 3; i++) {
            mvc.perform(get("/api/cases").with(httpBasic("staff", "x"))).andExpect(status().isUnauthorized());
        }
        login("staff", "test-staff").andExpect(status().isTooManyRequests());
        mvc.perform(get("/api/cases").with(httpBasic("staff", "test-staff"))).andExpect(status().isUnauthorized());
        // a demo reset clears the counters, not the lock
        simulator.reset(Space.SHARED);
        login("staff", "test-staff").andExpect(status().isTooManyRequests());
    }

    @Test
    void loginWorksWithoutRedis() {
        StringRedisTemplate down = mock(StringRedisTemplate.class);
        when(down.opsForValue()).thenThrow(new RedisConnectionFailureException("down"));
        when(down.delete(anyString())).thenThrow(new RedisConnectionFailureException("down"));
        LoginLimiter limiter = new LoginLimiter(down);
        assertThatCode(() -> {
            for (int i = 0; i < 10; i++) {
                limiter.beforeTry("staff");
            }
            limiter.succeeded("staff");
        }).doesNotThrowAnyException();
    }
}
