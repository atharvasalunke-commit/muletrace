package com.muletrace.service;

import com.muletrace.dto.Counters;
import com.muletrace.entity.Transaction;
import com.muletrace.repository.AccountRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Live 24h activity counters in Redis sorted sets, scored by time. They are for showing only:
 * the rule always reads MySQL, so a Redis problem never changes what is flagged.
 */
@Service
public class CounterService {

    private static final Logger log = LoggerFactory.getLogger(CounterService.class);
    private static final Duration WINDOW = Duration.ofHours(24);
    private static final String PREFIX = "mt:";

    private final StringRedisTemplate redis;
    private final AccountRepository accounts;

    public CounterService(StringRedisTemplate redis, AccountRepository accounts) {
        this.redis = redis;
        this.accounts = accounts;
    }

    /** Call for a completed transfer. */
    public void record(Transaction tx) {
        long at = tx.getCreatedAt().toInstant(ZoneOffset.UTC).toEpochMilli();
        long from = tx.getFromAccountId();
        long to = tx.getToAccountId();
        try {
            add(key("out", from), String.valueOf(tx.getId()), at);
            add(key("receivers", from), String.valueOf(to), at);
            add(key("in", to), String.valueOf(tx.getId()), at);
            add(key("payers", to), String.valueOf(from), at);
        } catch (DataAccessException e) {
            log.warn("Redis is down, counters skipped for transaction {}", tx.getId());
        }
    }

    public Counters read() {
        double since = Instant.now().minus(WINDOW).toEpochMilli();
        try {
            List<Counters.Account> rows = new ArrayList<>();
            for (var account : accounts.findAll()) {
                long id = account.getId();
                long out = count("out", id, since);
                long in = count("in", id, since);
                if (out + in > 0) {
                    rows.add(new Counters.Account(id, account.getHolderName(), out,
                            count("receivers", id, since), in, count("payers", id, since)));
                }
            }
            return new Counters("UP", rows);
        } catch (DataAccessException e) {
            return new Counters("DOWN", List.of());
        }
    }

    public void clear() {
        try {
            Set<String> keys = redis.keys(PREFIX + "*");
            if (!keys.isEmpty()) {
                redis.delete(keys);
            }
        } catch (DataAccessException e) {
            log.warn("Redis is down, counters not cleared");
        }
    }

    private static String key(String kind, long account) {
        return PREFIX + kind + ":" + account;
    }

    private void add(String key, String member, long at) {
        redis.opsForZSet().add(key, member, at);
        redis.expire(key, WINDOW.plusHours(1));
    }

    private long count(String kind, long account, double since) {
        Long n = redis.opsForZSet().count(key(kind, account), since, Double.MAX_VALUE);
        return n == null ? 0 : n;
    }
}
