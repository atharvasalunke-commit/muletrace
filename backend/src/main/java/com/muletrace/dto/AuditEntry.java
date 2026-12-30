package com.muletrace.dto;

import java.time.Instant;

public record AuditEntry(long id, Instant at, String actor, String action, String detail) {
}
