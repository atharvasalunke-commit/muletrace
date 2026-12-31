package com.muletrace.service;

import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Tokens that were logged out, so that a copy of one stops working too. Redis forgets each one when
 * the token would have expired anyway. If Redis is down, logging out only clears the browser.
 */
@Service
public class LoggedOutTokens {

    private static final Logger log = LoggerFactory.getLogger(LoggedOutTokens.class);
    private static final String PREFIX = "logout:";

    private final StringRedisTemplate redis;

    public LoggedOutTokens(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public void add(String tokenId, Instant expiresAt) {
        Duration left = Duration.between(Instant.now(), expiresAt);
        if (left.isPositive()) {
            try {
                redis.opsForValue().set(PREFIX + tokenId, "1", left.plusMinutes(2));
            } catch (DataAccessException e) {
                log.warn("Redis is down, a logged out token still works until it expires");
            }
        }
    }

    public boolean contains(String tokenId) {
        try {
            return redis.hasKey(PREFIX + tokenId);
        } catch (DataAccessException e) {
            log.warn("Redis is down, logged out tokens are not being checked");
            return false;
        }
    }
}
