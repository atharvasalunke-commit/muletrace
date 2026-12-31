package com.muletrace.dto;

import com.muletrace.entity.UserRole;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotNull @Pattern(regexp = USERNAME, message = "must be 3 to 30 of a-z, 0-9, _ . -")
        String username,
        @NotNull @Size(min = 8, max = 72) String password,
        @NotNull UserRole role) {

    public static final String USERNAME = "[a-z0-9_.-]{3,30}";
}
