package com.muletrace.dto;

import com.muletrace.entity.CaseStatus;
import java.math.BigDecimal;
import java.time.Instant;

public record CaseSummary(long id, CaseStatus status, double riskScore, long suspectAccountId, String suspectName,
        BigDecimal sourceAmount, BigDecimal heldAmount, BigDecimal withdrawnAmount, Instant createdAt) {
}
