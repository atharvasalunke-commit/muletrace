package com.muletrace.dto;

import com.muletrace.entity.RolloutMode;
import jakarta.validation.constraints.NotNull;

public record RolloutModeRequest(@NotNull RolloutMode mode) {
}
