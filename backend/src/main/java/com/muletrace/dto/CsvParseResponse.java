package com.muletrace.dto;

import java.util.List;

public record CsvParseResponse(
        String csv,
        String source,
        List<TransferRequest> transfers,
        List<String> warnings) {
}
