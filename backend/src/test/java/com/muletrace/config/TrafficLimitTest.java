package com.muletrace.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class TrafficLimitTest {

    private final AtomicLong time = new AtomicLong(1_800_000_000_000L);
    private final TrafficLimit limit = new TrafficLimit(time::get);

    @Test
    void oneAddressCannotSendEndlessRequests() {
        for (int i = 0; i < TrafficLimit.REQUESTS_A_MINUTE; i++) {
            assertThat(limit.allows("203.0.113.7")).isTrue();
        }
        assertThat(limit.allows("203.0.113.7")).isFalse();
        assertThat(limit.allows("198.51.100.9")).isTrue();

        time.addAndGet(60_000);
        assertThat(limit.allows("203.0.113.7")).isTrue();
    }

    @Test
    void oneAddressCannotDownloadEndlessly() {
        limit.sent("203.0.113.7", TrafficLimit.BYTES_AN_HOUR);
        assertThat(limit.allows("203.0.113.7")).isFalse();
        assertThat(limit.allows("198.51.100.9")).isTrue();

        time.addAndGet(60_000);
        assertThat(limit.allows("203.0.113.7")).isFalse();
        time.addAndGet(3_600_000);
        assertThat(limit.allows("203.0.113.7")).isTrue();
    }

    @Test
    void anIpv6BlockCountsAsOneAddress() {
        assertThat(TrafficLimit.key("2001:db8:1:2:aaaa:0:0:1")).isEqualTo(TrafficLimit.key("2001:db8:1:2:bbbb:0:0:9"));
        assertThat(TrafficLimit.key("203.0.113.7")).isEqualTo("203.0.113.7");
    }
}
