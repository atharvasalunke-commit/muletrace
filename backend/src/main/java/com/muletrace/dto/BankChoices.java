package com.muletrace.dto;

import java.util.List;

/** The banks and cities on offer. */
public record BankChoices(List<String> bankNames, List<String> cities) {
}
