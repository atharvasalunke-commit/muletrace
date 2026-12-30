package com.muletrace.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "fraud_cases")
public class FraudCase {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "trigger_transaction_id")
    private Long triggerTransactionId;

    @Column(name = "suspect_account_id")
    private Long suspectAccountId;

    @Column(name = "risk_score")
    private double riskScore;

    @JdbcTypeCode(SqlTypes.JSON)
    private List<String> reasons;

    @Column(name = "source_amount")
    private BigDecimal sourceAmount = BigDecimal.ZERO;

    @Column(name = "held_amount")
    private BigDecimal heldAmount = BigDecimal.ZERO;

    @Column(name = "withdrawn_amount")
    private BigDecimal withdrawnAmount = BigDecimal.ZERO;

    @Enumerated(EnumType.STRING)
    private CaseStatus status = CaseStatus.OPEN;

    /** The time of the transfer that raised the alert, in UTC. */
    @Column(name = "created_at")
    private LocalDateTime createdAt;

    /** The last generated report. */
    @Column(columnDefinition = "text")
    private String report;

    protected FraudCase() {
    }

    public FraudCase(Transaction trigger, double riskScore, List<String> reasons) {
        this.triggerTransactionId = trigger.getId();
        this.suspectAccountId = trigger.getFromAccountId();
        this.riskScore = riskScore;
        this.reasons = reasons;
        this.createdAt = trigger.getCreatedAt();
    }

    public void totals(BigDecimal source, BigDecimal held, BigDecimal withdrawn) {
        this.sourceAmount = source;
        this.heldAmount = held;
        this.withdrawnAmount = withdrawn;
    }

    public void updateHeld(BigDecimal held) {
        this.heldAmount = held;
        if (held.compareTo(BigDecimal.ZERO) == 0) {
            this.status = CaseStatus.CLOSED;
        }
    }

    public void setReport(String report) {
        this.report = report;
    }

    public Long getId() {
        return id;
    }

    public Long getTriggerTransactionId() {
        return triggerTransactionId;
    }

    public Long getSuspectAccountId() {
        return suspectAccountId;
    }

    public double getRiskScore() {
        return riskScore;
    }

    public List<String> getReasons() {
        return reasons;
    }

    public BigDecimal getSourceAmount() {
        return sourceAmount;
    }

    public BigDecimal getHeldAmount() {
        return heldAmount;
    }

    public BigDecimal getWithdrawnAmount() {
        return withdrawnAmount;
    }

    public CaseStatus getStatus() {
        return status;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
