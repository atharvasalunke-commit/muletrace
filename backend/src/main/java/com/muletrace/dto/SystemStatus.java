package com.muletrace.dto;

import java.util.Map;

public record SystemStatus(long resetAt, Database database, Counters redis, Model model) {

    public record Database(long accounts, long transactions, long cases) {
    }

    public record Model(boolean up, Map<Long, Double> scores) {
    }
}
