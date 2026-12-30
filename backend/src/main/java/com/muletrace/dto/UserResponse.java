package com.muletrace.dto;

import com.muletrace.entity.UserRole;

public record UserResponse(String username, UserRole role) {
}
