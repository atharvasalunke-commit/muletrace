package com.muletrace.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record AllowlistRequest(@NotNull Long accountId, @NotBlank String reason) {
}
