package com.muletrace.dto;

import com.muletrace.entity.CaseRole;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** What Auto hold would have done about one suspect. Nothing in it is really frozen or held. */
public record ShadowAlert(long transactionId, long suspectAccountId, String suspectName, double riskScore,
        List<String> reasons, BigDecimal sourceAmount, BigDecimal wouldHold, BigDecimal withdrawnAmount,
        /** What the suspect still sent on after the alert, because nothing stopped it. */
        BigDecimal sentAfterAlert,
        Instant createdAt, List<Member> accounts, List<CaseResponse.Transfer> transfers) {

    public record Member(long id, String name, CaseRole role, BigDecimal wouldHold) {
    }
}
