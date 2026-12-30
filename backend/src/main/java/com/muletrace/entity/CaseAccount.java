package com.muletrace.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

@Entity
@Table(name = "case_accounts")
@IdClass(CaseAccountId.class)
public class CaseAccount {

    @Id
    @Column(name = "case_id")
    private Long caseId;

    @Id
    @Column(name = "account_id")
    private Long accountId;

    @Enumerated(EnumType.STRING)
    private CaseRole role;

    @Column(name = "tainted_amount")
    private BigDecimal taintedAmount;

    @Column(name = "held_amount")
    private BigDecimal heldAmount;

    /** Cleared by a person as innocent. */
    private boolean released;

    @Column(name = "released_by")
    private String releasedBy;

    /** UTC. */
    @Column(name = "released_at")
    private LocalDateTime releasedAt;

    protected CaseAccount() {
    }

    public CaseAccount(Long caseId, Long accountId, CaseRole role, BigDecimal tainted, BigDecimal held) {
        this.caseId = caseId;
        this.accountId = accountId;
        this.role = role;
        this.taintedAmount = tainted;
        this.heldAmount = held;
    }

    public Long getAccountId() {
        return accountId;
    }

    public CaseRole getRole() {
        return role;
    }

    public BigDecimal getHeldAmount() {
        return heldAmount;
    }

    public BigDecimal getTaintedAmount() {
        return taintedAmount;
    }

    public String getReleasedBy() {
        return releasedBy;
    }

    public boolean isReleased() {
        return released;
    }

    /** A new trace keeps the record of any release. */
    public void retraced(CaseRole newRole, BigDecimal tainted, BigDecimal held) {
        role = newRole;
        taintedAmount = tainted;
        heldAmount = released ? BigDecimal.ZERO : held;
    }

    public void releaseHold(String by) {
        released = true;
        releasedBy = by;
        releasedAt = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
        heldAmount = BigDecimal.ZERO;
    }
}
