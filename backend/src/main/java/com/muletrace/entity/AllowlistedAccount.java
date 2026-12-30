package com.muletrace.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Entity
@Table(name = "allowlisted_accounts")
public class AllowlistedAccount {

    @Id
    @Column(name = "account_id")
    private Long accountId;

    @Column(nullable = false)
    private String reason;

    @Column(name = "added_by", nullable = false, length = 64)
    private String addedBy;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    protected AllowlistedAccount() {
    }

    public AllowlistedAccount(Long accountId, String reason, String addedBy) {
        this.accountId = accountId;
        this.reason = reason;
        this.addedBy = addedBy;
        this.createdAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public Long getAccountId() {
        return accountId;
    }

    public String getReason() {
        return reason;
    }

    public String getAddedBy() {
        return addedBy;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
