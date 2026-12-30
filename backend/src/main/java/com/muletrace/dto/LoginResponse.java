package com.muletrace.dto;

import com.muletrace.entity.UserRole;

public record LoginResponse(String token, String username, UserRole role) {
}
