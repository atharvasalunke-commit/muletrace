package com.muletrace.service;

import com.muletrace.entity.Transaction;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Follows the scam money. No database here, so it is easy to test. */
public final class Tracer {

    public record Trace(
            /** Scam money left in each account that ever touched it, the suspect included. */
            Map<Long, BigDecimal> taint,
            Set<Long> victims,
            BigDecimal source,
            BigDecimal withdrawn,
            /** The transactions that carried scam money. */
            List<Transaction> carried) {

        /** Taint outside the victims: this is what gets held. */
        public BigDecimal held() {
            return taint.entrySet().stream()
                    .filter(e -> !victims.contains(e.getKey()))
                    .map(Map.Entry::getValue)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }
    }

    private Tracer() {
    }

    /**
     * @param transactions completed transactions, oldest first
     * @param alertId      the transaction that raised the alert. After it the traced money is on
     *                     hold, so it cannot move; only new money into the suspect still counts
     */
    public static Trace trace(List<Transaction> transactions, long suspect, long alertId) {
        Map<Long, BigDecimal> taint = new LinkedHashMap<>();
        Map<Long, Boolean> victimOrNot = new HashMap<>();
        BigDecimal source = BigDecimal.ZERO;
        BigDecimal withdrawn = BigDecimal.ZERO;
        List<Transaction> carried = new ArrayList<>();
        taint.put(suspect, BigDecimal.ZERO);

        for (Transaction t : transactions) {
            Long from = t.getFromAccountId();
            Long to = t.getToAccountId();
            BigDecimal moved = BigDecimal.ZERO;
            if (t.getId() <= alertId) {
                moved = t.getAmount().min(taint.getOrDefault(from, BigDecimal.ZERO));
                if (moved.signum() > 0) {
                    taint.merge(from, moved.negate(), BigDecimal::add);
                }
            }
            if (to != null && to == suspect) {
                BigDecimal fresh = t.getAmount().subtract(moved);
                source = source.add(fresh);
                moved = t.getAmount();
                if (fresh.signum() > 0) {
                    // an account that got scam money earlier stays a mule
                    victimOrNot.putIfAbsent(from, true);
                }
            }
            if (moved.signum() == 0) {
                continue;
            }
            carried.add(t);
            if (to == null) {
                withdrawn = withdrawn.add(moved);
            } else {
                taint.merge(to, moved, BigDecimal::add);
                if (to != suspect) {
                    victimOrNot.putIfAbsent(to, false);
                }
            }
        }

        Set<Long> victims = new LinkedHashSet<>();
        victimOrNot.forEach((account, victim) -> {
            if (victim && account != suspect) {
                victims.add(account);
                taint.putIfAbsent(account, BigDecimal.ZERO);
            }
        });

        BigDecimal left = taint.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        if (source.compareTo(left.add(withdrawn)) != 0) {
            throw new IllegalStateException(
                    "Trace does not balance: source " + source + ", left " + left + ", withdrawn " + withdrawn);
        }
        return new Trace(taint, victims, source, withdrawn, carried);
    }
}
