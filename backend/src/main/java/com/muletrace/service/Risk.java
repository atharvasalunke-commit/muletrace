package com.muletrace.service;

import java.util.List;

public record Risk(double score, List<String> reasons) {

    public static final double CUT_OFF = 0.80;

    public boolean flagged() {
        return score >= CUT_OFF;
    }
}
