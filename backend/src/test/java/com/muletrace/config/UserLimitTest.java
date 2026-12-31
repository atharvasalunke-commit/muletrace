package com.muletrace.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class UserLimitTest {

    private final UserLimit limit = new UserLimit();

    private int statusFor(String user) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteUser(user);
        MockHttpServletResponse response = new MockHttpServletResponse();
        limit.doFilter(request, response, (a, b) -> { });
        return response.getStatus();
    }

    @Test
    void oneUserCannotTakeEveryThread() throws Exception {
        CountDownLatch inside = new CountDownLatch(UserLimit.AT_ONCE);
        CountDownLatch leave = new CountDownLatch(1);
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < UserLimit.AT_ONCE; i++) {
                threads.submit(() -> {
                    MockHttpServletRequest request = new MockHttpServletRequest();
                    request.setRemoteUser("asha");
                    limit.doFilter(request, new MockHttpServletResponse(), (a, b) -> {
                        inside.countDown();
                        try {
                            leave.await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    });
                    return null;
                });
            }
            assertThat(inside.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(statusFor("asha")).isEqualTo(429);
            assertThat(statusFor("ravi")).isEqualTo(200);
            leave.countDown();
        }
        assertThat(statusFor("asha")).isEqualTo(200);
    }
}
