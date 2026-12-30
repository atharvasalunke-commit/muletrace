package com.muletrace.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record AllowlistRequest(@NotNull Long accountId, @NotBlank @Size(max = 200) String reason) {
}
