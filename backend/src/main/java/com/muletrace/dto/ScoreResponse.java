package com.muletrace.dto;

import java.util.List;

public record ScoreResponse(long transactionId, double riskScore, List<String> reasons, String modelVersion) {
}
