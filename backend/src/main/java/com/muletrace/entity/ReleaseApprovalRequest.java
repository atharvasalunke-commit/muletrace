package com.muletrace.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Entity
@Table(name = "release_requests")
public class ReleaseApprovalRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "case_id", nullable = false)
    private Long caseId;

    @Column(name = "account_id", nullable = false)
    private Long accountId;

    @Column(name = "requested_by", nullable = false, length = 64)
    private String requestedBy;

    @Column(name = "approved_by", length = 64)
    private String approvedBy;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ReleaseRequestStatus status;

    private String reason;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "decided_at")
    private LocalDateTime decidedAt;

    protected ReleaseApprovalRequest() {
    }

    public ReleaseApprovalRequest(Long caseId, Long accountId, String requestedBy, String reason) {
        this.caseId = caseId;
        this.accountId = accountId;
        this.requestedBy = requestedBy;
        this.reason = reason;
        this.status = ReleaseRequestStatus.PENDING;
        this.createdAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public void approve(String checker) {
        this.approvedBy = checker;
        this.status = ReleaseRequestStatus.APPROVED;
        this.decidedAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public void reject(String checker) {
        this.approvedBy = checker;
        this.status = ReleaseRequestStatus.REJECTED;
        this.decidedAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public Long getId() { return id; }
    public Long getCaseId() { return caseId; }
    public Long getAccountId() { return accountId; }
    public String getRequestedBy() { return requestedBy; }
    public String getApprovedBy() { return approvedBy; }
    public ReleaseRequestStatus getStatus() { return status; }
    public String getReason() { return reason; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getDecidedAt() { return decidedAt; }
}
