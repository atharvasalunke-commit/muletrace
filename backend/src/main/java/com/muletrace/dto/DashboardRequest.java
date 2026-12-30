package com.muletrace.dto;

import com.muletrace.entity.Widget;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/** No user and no role here: a user changes only their own dashboard, never their role. */
public record DashboardRequest(@NotBlank @Size(max = 80) String title, @NotNull List<@NotNull Widget> widgets) {
}
