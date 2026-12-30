package com.muletrace.dto;

import java.math.BigDecimal;

public record AccountSummary(long id, String name, BigDecimal balance, BigDecimal heldAmount, String status) {
}
