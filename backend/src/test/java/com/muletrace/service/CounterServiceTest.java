package com.muletrace.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.muletrace.repository.AccountRepository;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

class CounterServiceTest {

    @Test
    void aDeadRedisBreaksNothing() {
        LettuceConnectionFactory nothingThere = new LettuceConnectionFactory("127.0.0.1", 1);
        nothingThere.afterPropertiesSet();
        nothingThere.start();
        try {
            CounterService counters =
                    new CounterService(new StringRedisTemplate(nothingThere), Mockito.mock(AccountRepository.class));

            assertThatCode(() -> counters.clear(Space.SHARED)).doesNotThrowAnyException();
            assertThat(counters.read(Space.SHARED).accounts()).isEmpty();
        } finally {
            nothingThere.destroy();
        }
    }
}
