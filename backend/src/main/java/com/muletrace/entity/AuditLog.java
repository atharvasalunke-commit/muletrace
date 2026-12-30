package com.muletrace.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Entity
@Table(name = "audit_logs")
public class AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_type", nullable = false, length = 40)
    private String eventType;

    @Column(nullable = false, length = 64)
    private String actor;

    @Column(name = "case_id")
    private Long caseId;

    @Column(name = "account_id")
    private Long accountId;

    @Column(nullable = false, length = 500)
    private String details;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    protected AuditLog() {
    }

    public AuditLog(String eventType, String actor, Long caseId, Long accountId, String details) {
        this.eventType = eventType;
        this.actor = actor;
        this.caseId = caseId;
        this.accountId = accountId;
        this.details = details.length() > 500 ? details.substring(0, 500) : details;
        this.createdAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public Long getId() { return id; }
    public String getEventType() { return eventType; }
    public String getActor() { return actor; }
    public Long getCaseId() { return caseId; }
    public Long getAccountId() { return accountId; }
    public String getDetails() { return details; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
