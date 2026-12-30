package com.muletrace.service;

import com.muletrace.entity.Transaction;
import com.muletrace.entity.TransactionStatus;
import com.muletrace.entity.TransactionType;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Maintains real-time 24-hour rolling counters in Redis sorted sets.
 * Fails gracefully with a warning if Redis is temporarily unavailable so committed transfers never break.
 */
@Service
public class RedisCounterService {

    private static final Logger log = LoggerFactory.getLogger(RedisCounterService.class);
    private static final long WINDOW_MILLIS = Duration.ofHours(24).toMillis();

    private final ObjectProvider<StringRedisTemplate> redisProvider;
    private final boolean enabled;

    public RedisCounterService(ObjectProvider<StringRedisTemplate> redisProvider,
            @Value("${muletrace.redis.enabled:true}") boolean enabled) {
        this.redisProvider = redisProvider;
        this.enabled = enabled;
    }

    public void record(Transaction tx) {
        if (!enabled || tx.getStatus() != TransactionStatus.COMPLETED) {
            return;
        }
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            return;
        }
        try {
            long now = tx.getCreatedAt().toInstant(ZoneOffset.UTC).toEpochMilli();
            long cutoff = now - WINDOW_MILLIS;
            String from = String.valueOf(tx.getFromAccountId());
            String txMember = tx.getId() + ":" + tx.getAmount().toPlainString();

            zaddTrim(redis, "mt:out:" + from, txMember, now, cutoff);
            if (tx.getType() == TransactionType.TRANSFER && tx.getToAccountId() != null) {
                String to = String.valueOf(tx.getToAccountId());
                zaddTrim(redis, "mt:in:" + to, txMember, now, cutoff);
                zaddTrim(redis, "mt:fanout:" + from, to, now, cutoff);
                zaddTrim(redis, "mt:fanin:" + to, from, now, cutoff);
            }
        } catch (RuntimeException e) {
            log.warn("Redis counter update skipped for tx {}: {}", tx.getId(), e.getMessage());
        }
    }

    private void zaddTrim(StringRedisTemplate redis, String key, String member, long score, long cutoff) {
        redis.opsForZSet().add(key, member, score);
        redis.opsForZSet().removeRangeByScore(key, Double.NEGATIVE_INFINITY, cutoff - 1);
        redis.expire(key, Duration.ofHours(25));
    }

    public String ping() {
        if (!enabled) {
            return "DISABLED";
        }
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            return "UNAVAILABLE";
        }
        try {
            var factory = redis.getConnectionFactory();
            if (factory == null) {
                return "UNAVAILABLE";
            }
            try (var conn = factory.getConnection()) {
                String pong = conn.ping();
                return pong != null ? "UP" : "DOWN";
            }
        } catch (RuntimeException e) {
            return "DOWN";
        }
    }

    public Map<String, Object> metrics(long accountId) {
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (!enabled || redis == null) {
            return Map.of("accountId", accountId, "status", "DISABLED");
        }
        try {
            Long outCount = redis.opsForZSet().zCard("mt:out:" + accountId);
            Long inCount = redis.opsForZSet().zCard("mt:in:" + accountId);
            Long fanOut = redis.opsForZSet().zCard("mt:fanout:" + accountId);
            Long fanIn = redis.opsForZSet().zCard("mt:fanin:" + accountId);
            return Map.of(
                    "accountId", accountId,
                    "status", "UP",
                    "outCount24h", outCount == null ? 0 : outCount,
                    "inCount24h", inCount == null ? 0 : inCount,
                    "fanOut24h", fanOut == null ? 0 : fanOut,
                    "fanIn24h", fanIn == null ? 0 : fanIn);
        } catch (RuntimeException e) {
            return Map.of("accountId", accountId, "status", "DOWN");
        }
    }
}
