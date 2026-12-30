package com.muletrace.dto;

import java.util.List;

/** One prompt for an AI tool that covers every bank, and a ready-made answer to it. */
public record BankStory(List<String> banks, String prompt, String sample) {
}
