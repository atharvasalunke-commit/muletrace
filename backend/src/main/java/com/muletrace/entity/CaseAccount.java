package com.muletrace.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.math.BigDecimal;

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

    public void releaseHold() {
        heldAmount = BigDecimal.ZERO;
    }
}
