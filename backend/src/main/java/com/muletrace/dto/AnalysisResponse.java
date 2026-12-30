package com.muletrace.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.muletrace.entity.CaseRole;
import java.math.BigDecimal;
import java.util.List;

public record AnalysisResponse(int payments, int blocked, List<Case> cases) {

    public record Case(String suspect, BigDecimal stolen, BigDecimal held, BigDecimal lost, List<String> reasons,
            List<Account> accounts, List<Move> moves) {
    }

    /**
     * A payment that carried traced money, or a move between one person's own accounts ("from" and
     * "to" are then the same). "to" is null for a cash withdrawal. A blocked move was refused because the
     * person was already frozen. The last three are left out when only one bank's file was checked.
     */
    public record Move(String from, String to, BigDecimal amount,
            @JsonInclude(JsonInclude.Include.NON_NULL) String bank,
            @JsonInclude(JsonInclude.Include.NON_NULL) String toBank,
            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean blocked) {
    }

    public record Account(String name, CaseRole role, BigDecimal held) {
    }
}
