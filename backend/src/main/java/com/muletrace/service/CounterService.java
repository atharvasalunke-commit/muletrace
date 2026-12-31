package com.muletrace.service;

import com.muletrace.dto.Counters;
import com.muletrace.entity.Account;
import com.muletrace.entity.Transaction;
import com.muletrace.repository.AccountRepository;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisCallback;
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

    public Counters read(Space space) {
        double since = Instant.now().minus(WINDOW).toEpochMilli();
        try {
            List<Account> all = accounts.findByIdBetween(space.start(), space.end());
            // all the counts in one trip to Redis: 4 for each account, in this order
            List<Object> counts = redis.executePipelined((RedisCallback<Object>) connection -> {
                for (Account account : all) {
                    for (String kind : List.of("out", "receivers", "in", "payers")) {
                        connection.zSetCommands().zCount(
                                key(kind, account.getId()).getBytes(StandardCharsets.UTF_8), since, Double.MAX_VALUE);
                    }
                }
                return null;
            });
            List<Counters.Account> rows = new ArrayList<>();
            for (int i = 0; i < all.size(); i++) {
                long out = (Long) counts.get(4 * i);
                long in = (Long) counts.get(4 * i + 2);
                if (out + in > 0) {
                    rows.add(new Counters.Account(all.get(i).getId(), all.get(i).getHolderName(), out,
                            (Long) counts.get(4 * i + 1), in, (Long) counts.get(4 * i + 3)));
                }
            }
            return new Counters("UP", rows);
        } catch (DataAccessException e) {
            return new Counters("DOWN", List.of());
        }
    }

    public void clear(Space space) {
        try {
            List<String> keys = redis.keys(PREFIX + "*").stream()
                    .filter(k -> space.contains(Long.parseLong(k.substring(k.lastIndexOf(':') + 1))))
                    .toList();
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
}
