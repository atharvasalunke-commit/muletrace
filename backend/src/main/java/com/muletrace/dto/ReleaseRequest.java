package com.muletrace.dto;

import jakarta.validation.constraints.NotNull;

public record ReleaseRequest(@NotNull Long accountId) {
}
