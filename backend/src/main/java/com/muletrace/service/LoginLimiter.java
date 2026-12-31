package com.muletrace.service;

import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Stops password guessing: after 5 wrong tries a username waits 5 minutes. Redis deletes the
 * count by itself when the time is up. If Redis is down, logging in works without the limit.
 */
@Service
public class LoginLimiter {

    static final int TRIES = 5;
    static final int TRIES_PER_ADDRESS = 50;
    static final int ACCOUNTS_PER_ADDRESS = 20;
    private static final Duration WAIT = Duration.ofMinutes(5);
    private static final Logger log = LoggerFactory.getLogger(LoginLimiter.class);
    // usernames cannot contain ":", so they never clash with the names below. Not "mt:", which a demo reset clears
    private static final String PREFIX = "login:";

    private final StringRedisTemplate redis;

    public LoginLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /**
     * Call before checking a password. The try is counted first, so guesses sent at the same
     * moment cannot all slip through. The wait runs from the last allowed try.
     */
    public void beforeTry(String username) {
        count(username, TRIES, WAIT, "Too many wrong passwords.");
    }

    /** One computer trying many usernames. Only wrong passwords count, see failedFrom. */
    public void checkAddress(String address) {
        try {
            String wrong = redis.opsForValue().get(PREFIX + "ip:" + address);
            if (wrong != null && Long.parseLong(wrong) >= TRIES_PER_ADDRESS) {
                throw new TooManyTriesException("Too many wrong passwords.", WAIT.toMinutes());
            }
        } catch (DataAccessException e) {
            log.warn("Redis is down, wrong passwords are not being counted");
        }
    }

    public void failedFrom(String address) {
        count("ip:" + address, Integer.MAX_VALUE, WAIT, "");
    }

    /** Each new account gets its own sample data, so one computer may not make them endlessly. */
    public void beforeRegister(String address) {
        count("register:" + address, ACCOUNTS_PER_ADDRESS, Duration.ofMinutes(10), "Too many new accounts.");
    }

    private void count(String name, int allowed, Duration wait, String problem) {
        String key = PREFIX + name;
        try {
            Long tries = redis.opsForValue().increment(key);
            if (tries == null || tries <= allowed) {
                redis.expire(key, wait);
                return;
            }
            Long seconds = redis.getExpire(key);
            if (seconds == null || seconds < 0) {
                // the app stopped between the two steps above: never lock someone out for good
                redis.expire(key, wait);
                seconds = wait.toSeconds();
            }
            throw new TooManyTriesException(problem, Math.max(1, (seconds + 59) / 60));
        } catch (DataAccessException e) {
            log.warn("Redis is down, tries are not being counted");
        }
    }

    public void succeeded(String username) {
        try {
            redis.delete(PREFIX + username);
        } catch (DataAccessException e) {
            log.warn("Redis is down, login tries not cleared");
        }
    }
}
