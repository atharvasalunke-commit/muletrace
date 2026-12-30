package com.muletrace.dto;

import java.util.List;

/**
 * @param alone    scam trails each bank finds with only its own file
 * @param shared   people whose name appears in more than one file
 * @param together the result over all files put in time order
 * @param path     what a flagged mule did between their own accounts
 * @param csv      that merged file, so that it can be shown on the dashboard; null when it has
 *                 moves between own accounts, which the dashboard cannot hold
 */
public record BankReport(List<Alone> alone, List<Person> shared, AnalysisResponse together, List<Step> path,
        String csv) {

    public record Alone(String bank, int cases) {
    }

    /** "toBank" is null for cash. A stopped step was refused because the person was already frozen. */
    public record Step(String time, String bank, String person, String toBank, java.math.BigDecimal amount,
            boolean stopped) {
    }

    /** "role" is null when the person is in no scam trail. */
    public record Person(String name, List<String> banks, String role) {
    }
}
