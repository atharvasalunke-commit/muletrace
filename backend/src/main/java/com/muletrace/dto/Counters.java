package com.muletrace.dto;

import java.util.List;

/** Live 24h activity from Redis. "redis" is UP or DOWN. */
public record Counters(String redis, List<Account> accounts) {

    public record Account(long accountId, String name, long transfersOut, long receivers, long transfersIn,
            long payers) {
    }
}
