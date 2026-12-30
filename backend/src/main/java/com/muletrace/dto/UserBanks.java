package com.muletrace.dto;

import java.util.List;

/** The choices on offer, and the banks picked at random for this user. */
public record UserBanks(List<String> bankNames, List<String> cities, List<UserBank> chosen) {
}
