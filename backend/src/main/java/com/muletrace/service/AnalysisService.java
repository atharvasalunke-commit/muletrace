package com.muletrace.service;

import com.muletrace.dto.AnalysisResponse;
import com.muletrace.dto.BankReport;
import com.muletrace.dto.Features;
import com.muletrace.entity.CaseRole;
import com.muletrace.entity.Transaction;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.stereotype.Service;

/**
 * Runs the same rule and tracing over an uploaded file, in memory. It never touches the bank's
 * accounts and saves nothing. All rows are taken to be within 24 hours, oldest first, and
 * opening balances are unknown, so only a frozen suspect's payments are blocked.
 */
@Service
public class AnalysisService {

    static final int MAX_ROWS = 2000;
    private static final String TIME = "([01]\\d|2[0-3]):[0-5]\\d";
    private static final Set<String> CASH = Set.of("", "cash", "atm", "withdrawal");

    private record Alert(long suspect, long paymentId, Risk risk) {
    }

    /** One payment of a file. Accounts are numbered from 1; "to" is null for a cash withdrawal. */
    record Row(long from, Long to, BigDecimal amount) {
    }

    /** A row of a bank's file, with its time. "toBank" is set for "name@bank". */
    private record BankRow(Row row, int minute, String time, String bank, String toBank) {

        /** From one of a person's accounts to another one of theirs. */
        boolean hop() {
            return toBank != null && row.to() != null && row.to() == row.from();
        }
    }

    /** A move that is not in the trace itself: between own accounts, or refused after such a move. */
    private record OwnMove(int paymentId, long person, AnalysisResponse.Move move) {
    }

    // a move to an own account elsewhere is flagged when it is this large, this complete and this quick
    private static final BigDecimal HOP_FROM = BigDecimal.valueOf(10_000);
    private static final BigDecimal HOP_SHARE = new BigDecimal("0.80");
    private static final int HOP_MINUTES = 60;

    record Parsed(List<String> names, List<Row> rows) {
    }

    static Parsed parse(String csv) {
        Map<String, Long> ids = new LinkedHashMap<>();
        List<String> names = new ArrayList<>();
        List<Row> rows = new ArrayList<>();
        List<String> times = new ArrayList<>();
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
            times.add(cell.length > 3 ? cell[3].strip() : "");
        }
        if (rows.isEmpty()) {
            throw new BadRequestException("No payments found in the file");
        }
        return new Parsed(names, inTimeOrder(rows, times));
    }

    /** Sorted only when every row has a time such as 14:05; otherwise the file's order is kept. */
    private static List<Row> inTimeOrder(List<Row> rows, List<String> times) {
        if (!times.stream().allMatch(t -> t.matches(TIME))) {
            return rows;
        }
        return IntStream.range(0, rows.size()).boxed()
                .sorted(Comparator.comparing(times::get))
                .map(rows::get)
                .toList();
    }

    public AnalysisResponse analyze(String csv) {
        Parsed file = parse(csv);
        List<BankRow> rows = file.rows().stream().map(r -> new BankRow(r, 0, "", "", null)).toList();
        return run(file.names(), rows, new ArrayList<>());
    }

    /** "path" collects what flagged mules did with their own accounts. */
    private AnalysisResponse run(List<String> names, List<BankRow> rows, List<BankReport.Step> path) {
        List<Transaction> completed = new ArrayList<>();
        List<Alert> alerts = new ArrayList<>();
        Map<Long, BigDecimal> moneyIn = new HashMap<>();
        Map<Long, BigDecimal> moneyOut = new HashMap<>();
        Map<Long, Set<Long>> paid = new HashMap<>();
        Map<Long, Integer> lastIn = new HashMap<>();
        // suspects and mules of a case are not flagged again
        Set<Long> inACase = new HashSet<>();
        Set<Long> frozen = new HashSet<>();
        Set<Long> hoppers = new HashSet<>();
        List<OwnMove> own = new ArrayList<>();
        int payments = 0;
        int blocked = 0;

        for (BankRow next : rows) {
            payments++;
            long from = next.row().from();
            Long to = next.row().to();
            BigDecimal amount = next.row().amount();
            if (frozen.contains(from)) {
                blocked++;
                if (hoppers.contains(from)) {
                    path.add(step(names, next, true));
                    own.add(new OwnMove(payments, from, move(names, next, true)));
                }
                continue;
            }
            Risk risk;
            if (next.hop()) {
                // their own money moving, so it is not a payment to anyone
                risk = hopRule(moneyIn.get(from), lastIn.get(from), next);
                path.add(step(names, next, false));
                own.add(new OwnMove(payments, from, move(names, next, false)));
            } else {
                completed.add(Transaction.uploaded(payments, from, to, amount));
                moneyOut.merge(from, amount, BigDecimal::add);
                if (to == null) {
                    if (next.toBank() == null && path.stream().anyMatch(s -> s.person().equals(name(names, from)))) {
                        path.add(step(names, next, false));
                    }
                    continue;
                }
                moneyIn.merge(to, amount, BigDecimal::add);
                lastIn.put(to, next.minute());
                paid.computeIfAbsent(from, k -> new HashSet<>()).add(to);
                risk = RiskService.rule(features(moneyIn.get(from), moneyOut.get(from), paid.get(from).size()));
            }
            if (risk.flagged() && !inACase.contains(from)) {
                alerts.add(new Alert(from, payments, risk));
                frozen.add(from);
                if (next.hop()) {
                    hoppers.add(from);
                }
                Tracer.Trace soFar = Tracer.trace(completed, from, payments);
                soFar.taint().keySet().stream().filter(a -> !soFar.victims().contains(a)).forEach(inACase::add);
            }
        }
        List<AnalysisResponse.Case> cases = alerts.stream()
                .map(alert -> toCase(alert, completed, names, rows, own))
                .toList();
        // only the moves of people who were flagged
        Set<String> flagged = alerts.stream().map(a -> name(names, a.suspect())).collect(Collectors.toSet());
        path.removeIf(s -> !flagged.contains(s.person()));
        return new AnalysisResponse(payments, blocked, cases);
    }

    /** Scam money often goes to the mule's own account in another bank before anyone can stop it. */
    private static Risk hopRule(BigDecimal received, Integer receivedAt, BankRow move) {
        BigDecimal amount = move.row().amount();
        if (received == null || received.compareTo(HOP_FROM) < 0
                || amount.compareTo(received.multiply(HOP_SHARE)) < 0
                || move.minute() - receivedAt > HOP_MINUTES) {
            return new Risk(0.10, List.of());
        }
        int share = amount.multiply(BigDecimal.valueOf(100)).divide(received, 0, RoundingMode.HALF_UP).min(
                BigDecimal.valueOf(100)).intValue();
        return new Risk(0.90, List.of(
                "Moved " + share + "% of the money received to their own account at " + move.toBank(),
                "Did so " + (move.minute() - receivedAt) + " minutes after receiving it"));
    }

    private static BankReport.Step step(List<String> names, BankRow row, boolean stopped) {
        String to = row.row().to() == null ? null
                : row.hop() ? row.toBank() : name(names, row.row().to());
        return new BankReport.Step(row.time(), row.bank(), name(names, row.row().from()), to,
                row.row().amount(), stopped);
    }

    private static AnalysisResponse.Move move(List<String> names, BankRow row, boolean blocked) {
        String bank = row.bank().isEmpty() ? null : row.bank();
        Long to = row.row().to();
        return new AnalysisResponse.Move(name(names, row.row().from()), to == null ? null : name(names, to),
                row.row().amount(), bank, to == null ? null : row.toBank() != null ? row.toBank() : bank,
                bank == null ? null : blocked);
    }

    private static String name(List<String> names, long id) {
        return names.get((int) (id - 1));
    }

    private record BankFile(String name, String csv) {
    }

    /**
     * A line without a comma is a heading. AI tools decorate them ("**For HDFC Bank Pune:**"), so
     * signs around the name and the word "for" are dropped. A heading may have no payments under it.
     */
    static List<BankFile> sections(String file) {
        Map<String, StringBuilder> parts = new LinkedHashMap<>();
        StringBuilder current = null;
        int line = 0;
        for (String row : file.split("\\R")) {
            line++;
            String text = row.strip();
            if (text.isEmpty() || text.startsWith("```")) {
                continue;
            }
            if (!text.contains(",")) {
                String name = text.replaceAll("^[^\\p{L}\\p{N}]+|[^\\p{L}\\p{N}]+$", "").replaceFirst("(?i)^for\\s+", "");
                current = parts.computeIfAbsent(name, k -> new StringBuilder());
            } else if (current != null) {
                current.append(text).append('\n');
            } else if (!text.toLowerCase().startsWith("from,")) {
                throw bad(line, "needs a heading above it, such as for HDFC Bank Pune:");
            }
        }
        List<BankFile> banks = parts.entrySet().stream()
                .map(e -> new BankFile(e.getKey(), e.getValue().toString()))
                .toList();
        if (banks.stream().filter(b -> !b.csv().isEmpty()).count() < 2) {
            throw new BadRequestException("Needs payments for at least two banks, each under a heading such as "
                    + "for HDFC Bank Pune:");
        }
        return banks;
    }

    /** AI tools shorten bank names, such as "PNB Pune". Null if it could be no bank or several. */
    private static String findBank(String written, List<String> headings) {
        if (headings.contains(written)) {
            return written;
        }
        String wanted = shortName(written);
        List<String> same = headings.stream().filter(h -> shortName(h).equals(wanted)).toList();
        if (same.isEmpty() && !wanted.isEmpty()) {
            // without its city
            same = headings.stream().filter(h -> shortName(h).startsWith(wanted + " ")).toList();
        }
        return same.size() == 1 ? same.getFirst() : null;
    }

    private static String shortName(String bank) {
        return bank.toLowerCase().replace("state bank of india", "sbi").replace("punjab national bank", "pnb")
                .replaceAll("\\bbank\\b|[^\\p{L}\\p{N}]+", " ").replaceAll(" +", " ").strip();
    }

    /** The same move written a second time, under the bank that receives it. */
    private static boolean writtenTwice(BankRow self, List<BankRow> rows) {
        return rows.stream().anyMatch(r -> r.hop() && r.row().from() == self.row().from()
                && self.bank().equals(r.toBank()) && r.row().amount().compareTo(self.row().amount()) == 0);
    }

    /**
     * Each bank is checked alone, then all of them together. A person is matched across banks by
     * name only, which stands in for the shared identity number a real network would need.
     */
    public BankReport acrossBanks(String file) {
        List<BankFile> all = sections(file);
        List<String> headings = all.stream().map(BankFile::name).toList();
        List<BankFile> banks = all.stream().filter(b -> !b.csv().isEmpty()).toList();
        List<BankReport.Alone> alone = new ArrayList<>();
        Map<String, Set<String>> seenIn = new LinkedHashMap<>();
        Map<String, Long> ids = new LinkedHashMap<>();
        List<String> names = new ArrayList<>();
        List<BankRow> rows = new ArrayList<>();
        StringBuilder merged = new StringBuilder();
        Map<BankRow, BadRequestException> toSelf = new LinkedHashMap<>();
        Map<String, String> ownRows = new LinkedHashMap<>();

        for (BankFile bank : banks) {
            int line = 0;
            StringBuilder own = new StringBuilder();
            for (String row : bank.csv().split("\\R")) {
                line++;
                String text = row.strip();
                if (text.isEmpty() || text.startsWith("```") || text.toLowerCase().startsWith("from,")) {
                    continue;
                }
                String where = bank.name() + " line " + line + ": ";
                String[] cell = text.split(",", -1);
                if (cell.length < 4 || !cell[3].strip().matches(TIME)) {
                    throw new BadRequestException(where + "needs a time such as 14:05");
                }
                String[] to = cell[1].strip().split("@", 2);
                String toBank = to.length == 2 ? findBank(to[1].strip(), headings) : null;
                if (to.length == 2 && toBank == null) {
                    throw new BadRequestException(where + "no section for the bank " + to[1].strip());
                }
                String time = cell[3].strip();
                try {
                    long from = id(cell[0].strip(), ids, names, line);
                    Long target = CASH.contains(to[0].strip().toLowerCase()) ? null
                            : id(to[0].strip(), ids, names, line);
                    BankRow next = new BankRow(new Row(from, target, amount(cell[2].strip(), line)),
                            Integer.parseInt(time.substring(0, 2)) * 60 + Integer.parseInt(time.substring(3)),
                            time, bank.name(), toBank);
                    if (target != null && target == from && (toBank == null || toBank.equals(bank.name()))) {
                        toSelf.put(next, new BadRequestException(where + "an account cannot pay itself. For a move to "
                                + "their own account at another bank, write NAME@BANK in the to column"));
                        continue;
                    }
                    rows.add(next);
                    // this bank alone cannot tell who owns an account at another bank
                    own.append(cell[0]).append(',')
                            .append(toBank == null || toBank.equals(bank.name()) ? to[0]
                                    : "account " + target + "@" + headings.indexOf(toBank))
                            .append(',').append(cell[2]).append(',').append(time).append('\n');
                    seenIn.computeIfAbsent(name(names, from), k -> new LinkedHashSet<>()).add(bank.name());
                    if (target != null) {
                        seenIn.computeIfAbsent(name(names, target), k -> new LinkedHashSet<>())
                                .add(toBank != null ? toBank : bank.name());
                    }
                } catch (BadRequestException e) {
                    throw new BadRequestException(bank.name() + ": " + e.getMessage());
                }
                merged.append(cell[0]).append(',').append(to[0]).append(',').append(cell[2]).append(',')
                        .append(time).append('\n');
            }
            ownRows.put(bank.name(), own.toString());
        }
        toSelf.forEach((row, problem) -> {
            if (!writtenTwice(row, rows)) {
                throw problem;
            }
        });
        ownRows.forEach((bank, csv) -> alone.add(new BankReport.Alone(bank,
                csv.isEmpty() ? 0 : analyze(csv).cases().size())));
        if (rows.size() > MAX_ROWS) {
            throw new BadRequestException("All files together can have at most " + MAX_ROWS + " payments");
        }
        rows.sort(Comparator.comparingInt(BankRow::minute));

        List<BankReport.Step> path = new ArrayList<>();
        AnalysisResponse together = run(names, rows, path);
        Map<String, CaseRole> roles = new HashMap<>();
        together.cases().forEach(c -> c.accounts().forEach(a -> roles.merge(a.name(), a.role(),
                (first, next) -> first == CaseRole.SUSPECT ? first : next)));
        List<BankReport.Person> shared = seenIn.entrySet().stream()
                .filter(e -> e.getValue().size() > 1)
                .map(e -> new BankReport.Person(e.getKey(), List.copyOf(e.getValue()),
                        roles.containsKey(e.getKey()) ? roles.get(e.getKey()).name() : null))
                .sorted(Comparator.comparing((BankReport.Person p) -> p.role() == null))
                .toList();
        boolean hops = rows.stream().anyMatch(BankRow::hop);
        return new BankReport(alone, shared, together, path, hops ? null : merged.toString());
    }

    private static AnalysisResponse.Case toCase(Alert alert, List<Transaction> completed, List<String> names,
            List<BankRow> rows, List<OwnMove> own) {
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
        // payments are numbered from 1 in the order of the rows
        List<AnalysisResponse.Move> moves = new ArrayList<>(trace.carried().stream()
                .map(t -> move(names, rows.get(t.getId().intValue() - 1), false))
                .toList());
        // own moves count from when the person first had traced money
        own.stream()
                .filter(o -> trace.carried().stream().anyMatch(t -> t.getToAccountId() != null
                        && t.getToAccountId() == o.person() && t.getId() < o.paymentId()))
                .forEach(o -> moves.add(o.move()));
        return new AnalysisResponse.Case(names.get((int) (alert.suspect() - 1)), trace.source(), trace.held(),
                trace.withdrawn(), alert.risk().reasons(), accounts, moves);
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
