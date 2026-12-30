package com.muletrace.dto;

import jakarta.validation.constraints.NotNull;

public record ReleaseApprovalCreateRequest(@NotNull Long accountId, String reason) {
}
