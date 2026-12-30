package com.muletrace.dto;

import jakarta.validation.constraints.NotBlank;

public record CsvParseRequest(@NotBlank String text) {
}
