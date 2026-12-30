package com.muletrace.dto;

import jakarta.validation.constraints.NotBlank;

public record ExternalDbTestRequest(
        @NotBlank String url,
        @NotBlank String username,
        String password) {
}
