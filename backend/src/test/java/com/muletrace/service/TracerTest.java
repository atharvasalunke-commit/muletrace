package com.muletrace.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.muletrace.entity.Transaction;
import com.muletrace.entity.TransactionStatus;
import com.muletrace.entity.TransactionType;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class TracerTest {

    private static Transaction tx(long id, long from, Long to, long amount) {
        Transaction t = new Transaction(from, to, BigDecimal.valueOf(amount),
                to == null ? TransactionType.WITHDRAWAL : TransactionType.TRANSFER, TransactionStatus.COMPLETED);
        ReflectionTestUtils.setField(t, "id", id);
        return t;
    }

    private static final List<Transaction> DEMO = List.of(
            tx(1, 1, 2L, 50_000), tx(2, 2, 3L, 8_000), tx(3, 2, 4L, 8_000), tx(4, 2, 5L, 8_000),
            tx(5, 3, null, 8_000), tx(6, 2, 6L, 8_000));

    @Test
    void demoHolds42000AndLoses8000() {
        Tracer.Trace trace = Tracer.trace(DEMO, 2, 6);

        assertThat(trace.source()).isEqualByComparingTo("50000");
        assertThat(trace.held()).isEqualByComparingTo("42000");
        assertThat(trace.withdrawn()).isEqualByComparingTo("8000");
        assertThat(trace.taint().get(2L)).isEqualByComparingTo("18000");
        assertThat(trace.taint().get(3L)).isEqualByComparingTo("0");
        assertThat(trace.victims()).containsExactly(1L);
    }

    @Test
    void moneySentInCirclesIsCountedOnce() {
        Tracer.Trace trace = Tracer.trace(
                List.of(tx(1, 1, 2L, 1000), tx(2, 2, 3L, 600), tx(3, 3, 2L, 600), tx(4, 2, 4L, 1000)), 2, 4);

        assertThat(trace.source()).isEqualByComparingTo("1000");
        assertThat(trace.held()).isEqualByComparingTo("1000");
        assertThat(trace.victims()).containsExactly(1L); // 3 sent scam money back, so is not a victim
    }

    @Test
    void scamMoneyReturnedToTheVictimIsNotHeld() {
        Tracer.Trace trace = Tracer.trace(List.of(tx(1, 1, 2L, 1000), tx(2, 2, 1L, 300)), 2, 2);

        assertThat(trace.held()).isEqualByComparingTo("700");
        assertThat(trace.source()).isEqualByComparingTo("1000");
    }

    @Test
    void afterTheAlertAMuleSpendsOnlyItsOwnMoney() {
        List<Transaction> later = new java.util.ArrayList<>(DEMO);
        later.add(tx(7, 4, 9L, 5_000)); // M2 spends its own 5000
        later.add(tx(8, 1, 2L, 1_000)); // the victim pays again

        Tracer.Trace trace = Tracer.trace(later, 2, 6);

        assertThat(trace.taint().get(4L)).isEqualByComparingTo("8000");
        assertThat(trace.taint()).doesNotContainKey(9L);
        assertThat(trace.source()).isEqualByComparingTo("51000");
        assertThat(trace.held()).isEqualByComparingTo("43000");
    }
}
