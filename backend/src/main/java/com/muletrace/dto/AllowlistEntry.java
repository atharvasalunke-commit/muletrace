package com.muletrace.dto;

import java.time.Instant;

public record AllowlistEntry(long accountId, String name, String reason, String addedBy, Instant addedAt) {
}
