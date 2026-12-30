package com.muletrace.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Entity
@Table(name = "analyst_users")
public class AnalystUser {

    @Id
    @Column(length = 64)
    private String username;

    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    @Column(nullable = false, length = 100)
    private String roles;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    protected AnalystUser() {
    }

    public AnalystUser(String username, String passwordHash, String roles) {
        this.username = username;
        this.passwordHash = passwordHash;
        this.roles = roles;
        this.createdAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public String getUsername() { return username; }
    public String getPasswordHash() { return passwordHash; }
    public String getRoles() { return roles; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
