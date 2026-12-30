package com.muletrace.dto;

import com.muletrace.entity.Mode;
import jakarta.validation.constraints.NotNull;

public record ModeSetting(@NotNull Mode mode) {
}
