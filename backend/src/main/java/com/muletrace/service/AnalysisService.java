package com.muletrace.service;

import com.muletrace.dto.AnalysisResponse;
import com.muletrace.dto.Features;
import com.muletrace.entity.CaseRole;
import com.muletrace.entity.Transaction;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * Runs the same rule and tracing over an uploaded file, in memory. It never touches the bank's
 * accounts and saves nothing. All rows are taken to be within 24 hours, oldest first, and
 * opening balances are unknown, so only a frozen suspect's payments are blocked.
 */
@Service
public class AnalysisService {

    static final int MAX_ROWS = 2000;
    private static final Set<String> CASH = Set.of("", "cash", "atm", "withdrawal");

    private record Alert(long suspect, long paymentId, Risk risk) {
    }

    /** One payment of a file. Accounts are numbered from 1; "to" is null for a cash withdrawal. */
    record Row(long from, Long to, BigDecimal amount) {
    }

    record Parsed(List<String> names, List<Row> rows) {
    }

    static Parsed parse(String csv) {
        Map<String, Long> ids = new LinkedHashMap<>();
        List<String> names = new ArrayList<>();
        List<Row> rows = new ArrayList<>();
        int line = 0;

        for (String row : csv.split("\\R")) {
            line++;
            String text = row.strip();
            // AI tools often wrap the file in a code block
            if (text.isEmpty() || text.startsWith("```") || text.toLowerCase().startsWith("from,")) {
                continue;
            }
            String[] cell = text.split(",", -1);
            if (cell.length < 3) {
                throw bad(line, "needs from,to,amount");
            }
            if (rows.size() >= MAX_ROWS) {
                throw new BadRequestException("A file can have at most " + MAX_ROWS + " payments");
            }
            long from = id(cell[0].strip(), ids, names, line);
            Long to = CASH.contains(cell[1].strip().toLowerCase()) ? null : id(cell[1].strip(), ids, names, line);
            BigDecimal amount = amount(cell[2].strip(), line);
            if (to != null && to == from) {
                throw bad(line, "an account cannot pay itself");
            }
            rows.add(new Row(from, to, amount));
        }
        if (rows.isEmpty()) {
            throw new BadRequestException("No payments found in the file");
        }
        return new Parsed(names, rows);
    }

    public AnalysisResponse analyze(String csv) {
        Parsed file = parse(csv);
        List<String> names = file.names();
        List<Transaction> completed = new ArrayList<>();
        List<Alert> alerts = new ArrayList<>();
        Map<Long, BigDecimal> moneyIn = new HashMap<>();
        Map<Long, BigDecimal> moneyOut = new HashMap<>();
        Map<Long, Set<Long>> paid = new HashMap<>();
        // suspects and mules of a case are not flagged again
        Set<Long> inACase = new HashSet<>();
        Set<Long> frozen = new HashSet<>();
        int payments = 0;
        int blocked = 0;

        for (Row row : file.rows()) {
            payments++;
            long from = row.from();
            Long to = row.to();
            BigDecimal amount = row.amount();
            if (frozen.contains(from)) {
                blocked++;
                continue;
            }
            completed.add(Transaction.uploaded(payments, from, to, amount));
            moneyOut.merge(from, amount, BigDecimal::add);
            if (to == null) {
                continue;
            }
            moneyIn.merge(to, amount, BigDecimal::add);
            paid.computeIfAbsent(from, k -> new HashSet<>()).add(to);

            Risk risk = RiskService.rule(features(moneyIn.get(from), moneyOut.get(from), paid.get(from).size()));
            if (risk.flagged() && !inACase.contains(from)) {
                alerts.add(new Alert(from, payments, risk));
                frozen.add(from);
                Tracer.Trace soFar = Tracer.trace(completed, from, payments);
                soFar.taint().keySet().stream().filter(a -> !soFar.victims().contains(a)).forEach(inACase::add);
            }
        }
        List<AnalysisResponse.Case> cases = alerts.stream()
                .map(alert -> toCase(alert, completed, names))
                .toList();
        return new AnalysisResponse(payments, blocked, cases);
    }

    private static AnalysisResponse.Case toCase(Alert alert, List<Transaction> completed, List<String> names) {
        Tracer.Trace trace = Tracer.trace(completed, alert.suspect(), alert.paymentId());
        List<AnalysisResponse.Account> accounts = trace.taint().entrySet().stream()
                .map(e -> {
                    CaseRole role = e.getKey() == alert.suspect() ? CaseRole.SUSPECT
                            : trace.victims().contains(e.getKey()) ? CaseRole.VICTIM : CaseRole.MULE;
                    return new AnalysisResponse.Account(names.get((int) (e.getKey() - 1)), role,
                            role == CaseRole.VICTIM ? BigDecimal.ZERO : e.getValue());
                })
                .sorted(Comparator.comparing(AnalysisResponse.Account::role))
                .toList();
        return new AnalysisResponse.Case(names.get((int) (alert.suspect() - 1)), trace.source(), trace.held(),
                trace.withdrawn(), alert.risk().reasons(), accounts,
                trace.carried().stream()
                        .map(t -> new AnalysisResponse.Move(names.get((int) (t.getFromAccountId() - 1)),
                                t.getToAccountId() == null ? null : names.get((int) (t.getToAccountId() - 1)),
                                t.getAmount()))
                        .toList());
    }

    /** Only the two features the rule reads. */
    private static Features features(BigDecimal in, BigDecimal out, int fanOut) {
        double ratio = in == null ? 0 : Math.min(10, out.divide(in, 4, RoundingMode.HALF_UP).doubleValue());
        return new Features(ratio, 0, fanOut, 0, 0, 0);
    }

    private static long id(String name, Map<String, Long> ids, List<String> names, int line) {
        if (name.isEmpty() || name.length() > 40) {
            throw bad(line, "an account name must be 1 to 40 characters");
        }
        return ids.computeIfAbsent(name, n -> {
            names.add(n);
            return (long) names.size();
        });
    }

    private static BigDecimal amount(String text, int line) {
        try {
            BigDecimal value = new BigDecimal(text);
            if (value.signum() > 0 && value.precision() - value.scale() <= 12 && value.scale() <= 2) {
                return value;
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        throw bad(line, "amount must be a positive number without commas or symbols");
    }

    private static BadRequestException bad(int line, String why) {
        return new BadRequestException("Line " + line + ": " + why);
    }
}
