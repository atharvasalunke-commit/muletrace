package com.muletrace.dto;

import com.muletrace.entity.AccountStatus;
import com.muletrace.entity.CaseRole;
import com.muletrace.entity.CaseStatus;
import com.muletrace.entity.TransactionStatus;
import com.muletrace.entity.TransactionType;
import java.math.BigDecimal;
import java.util.List;

/** The shape in contracts/case-response.json. */
public record CaseResponse(long id, CaseStatus status, double riskScore, List<String> reasons,
        BigDecimal sourceAmount, BigDecimal heldAmount, BigDecimal withdrawnAmount,
        List<Member> accounts, List<Transfer> transfers) {

    public record Member(long id, String name, CaseRole role, AccountStatus status, BigDecimal heldAmount) {
    }

    public record Transfer(long id, long from, Long to, BigDecimal amount, TransactionType type,
            TransactionStatus status) {
    }
}
