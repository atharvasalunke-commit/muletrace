package com.muletrace.dto;

import com.muletrace.entity.TransactionStatus;
import com.muletrace.entity.TransactionType;
import java.math.BigDecimal;
import java.time.Instant;

public record TransactionResponse(long id, long from, String fromName, Long to, String toName,
        BigDecimal amount, TransactionType type, TransactionStatus status, Double riskScore, Instant createdAt) {
}
