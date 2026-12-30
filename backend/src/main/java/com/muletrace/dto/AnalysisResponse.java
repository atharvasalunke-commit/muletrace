package com.muletrace.dto;

import com.muletrace.entity.CaseRole;
import java.math.BigDecimal;
import java.util.List;

public record AnalysisResponse(int payments, int blocked, List<Case> cases) {

    public record Case(String suspect, BigDecimal stolen, BigDecimal held, BigDecimal lost, List<String> reasons,
            List<Account> accounts, List<Move> moves) {
    }

    /** A payment that carried traced money. "to" is null for a cash withdrawal. */
    public record Move(String from, String to, BigDecimal amount) {
    }

    public record Account(String name, CaseRole role, BigDecimal held) {
    }
}
