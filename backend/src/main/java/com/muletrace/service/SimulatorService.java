package com.muletrace.service;

import com.muletrace.dto.TransferRequest;
import com.muletrace.entity.TransactionType;
import com.muletrace.repository.TransactionRepository;
import jakarta.annotation.PreDestroy;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class SimulatorService {

    private static final Logger log = LoggerFactory.getLogger(SimulatorService.class);

    // Normal traffic uses only accounts 8 to 19, so the demo numbers stay exact.
    // Each account pays at most 3 fixed others, so it can never reach the rule's 4 receivers.
    private static final long FIRST_NORMAL = 8;
    private static final int NORMAL_ACCOUNTS = 12;
    private static final int PAYEES = 3;

    private static final List<BigDecimal> SCALES =
            Stream.of("0.5", "0.75", "1.25", "1.5", "1.75", "2").map(BigDecimal::new).toList();

    private record Script(List<TransferRequest> steps) {
    }

    private static final List<Script> SCAMS = List.of(
            // the demo: split to mules, one withdraws. 42000 held, 8000 lost
            new Script(List.of(
                    transfer(1, 2, 50_000),
                    transfer(2, 3, 8_000),
                    transfer(2, 4, 8_000),
                    transfer(2, 5, 8_000),
                    withdrawal(3, 8_000),
                    transfer(2, 6, 8_000),
                    transfer(2, 7, 8_000))),
            // money passed along a chain before the split is noticed. 50000 held, 10000 lost
            new Script(List.of(
                    transfer(32, 33, 60_000),
                    transfer(33, 34, 30_000),
                    transfer(34, 35, 25_000),
                    withdrawal(35, 10_000),
                    transfer(33, 36, 7_000),
                    transfer(33, 37, 5_000),
                    transfer(33, 38, 5_000))),
            // a bigger theft where two mules withdraw early. 55000 held, 35000 lost
            new Script(List.of(
                    transfer(39, 40, 90_000),
                    transfer(40, 41, 20_000),
                    transfer(40, 42, 20_000),
                    withdrawal(41, 20_000),
                    withdrawal(42, 15_000),
                    transfer(40, 43, 20_000),
                    transfer(40, 44, 20_000))));

    private final TransferWorker worker;
    private final TransferService transfers;
    private final SeedService seed;
    private final CounterService counters;
    private final TransactionRepository transactions;
    private final long stepMillis;
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2);

    private ScheduledFuture<?> traffic;
    private boolean scamRunning;
    private final boolean randomAmounts;
    private BigDecimal lastScale = BigDecimal.ONE;
    // goes up on every reset, so steps queued before the reset are dropped
    private volatile int generation;
    // when the data was last replaced, so that open dashboards know to start again
    private volatile long resetAt = System.currentTimeMillis();

    public SimulatorService(TransferWorker worker, TransferService transfers, SeedService seed,
            TransactionRepository transactions, @Value("${muletrace.simulator.step-delay}") Duration stepDelay,
            CounterService counters,
            @Value("${muletrace.simulator.random-amounts}") boolean randomAmounts) {
        this.randomAmounts = randomAmounts;
        this.counters = counters;
        this.worker = worker;
        this.transfers = transfers;
        this.seed = seed;
        this.transactions = transactions;
        this.stepMillis = stepDelay.toMillis();
    }

    public synchronized void start() {
        if (traffic != null) {
            return;
        }
        int current = generation;
        traffic = scheduler.scheduleWithFixedDelay(() -> step(randomTransfer(), current),
                0, Math.max(stepMillis, 100), TimeUnit.MILLISECONDS);
    }

    /** Each call plays the next scam, on its own accounts, so each one makes its own case. */
    public synchronized void scam() {
        if (scamRunning) {
            throw new ConflictException("A scam is still running. Wait for it to finish.");
        }
        // every scam starts with its victim paying the suspect, so that payment shows it has run
        Script next = SCAMS.stream()
                .filter(scam -> !transactions.existsByFromAccountIdAndToAccountId(
                        scam.steps().getFirst().from(), scam.steps().getFirst().to()))
                .findFirst()
                .orElseThrow(() -> new ConflictException(
                        "All " + SCAMS.size() + " scams have run. Reset first."));
        scamRunning = true;
        int current = generation;
        BigDecimal scale = nextScale();
        List<TransferRequest> steps = next.steps().stream()
                .map(s -> new TransferRequest(s.from(), s.to(), s.amount().multiply(scale), s.type()))
                .toList();
        scheduler.execute(() -> runScam(steps, current));
    }

    /** Never the same as the run before, so the amounts on screen always change. */
    private BigDecimal nextScale() {
        if (randomAmounts) {
            List<BigDecimal> others = SCALES.stream().filter(s -> !s.equals(lastScale)).toList();
            lastScale = others.get(ThreadLocalRandom.current().nextInt(others.size()));
        }
        return lastScale;
    }

    public long resetAt() {
        return resetAt;
    }

    public synchronized void reset() {
        generation++;
        if (traffic != null) {
            traffic.cancel(false);
            traffic = null;
        }
        worker.run(() -> {
            seed.reset();
            counters.clear();
            return null;
        });
        scamRunning = false;
        resetAt = System.currentTimeMillis();
    }

    private void runScam(List<TransferRequest> steps, int current) {
        try {
            play(steps, current);
        } finally {
            synchronized (this) {
                if (current == generation) {
                    scamRunning = false;
                }
            }
        }
    }

    private void play(List<TransferRequest> script, int current) {
        for (TransferRequest request : script) {
            step(request, current);
            try {
                Thread.sleep(stepMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void step(TransferRequest request, int expected) {
        try {
            worker.run(() -> expected == generation ? transfers.process(request) : null);
        } catch (RuntimeException e) {
            // an exception here would silently stop the schedule
            log.error("Simulated transfer failed: {}", request, e);
        }
    }

    private static TransferRequest randomTransfer() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        int sender = random.nextInt(NORMAL_ACCOUNTS);
        int receiver = (sender + 1 + random.nextInt(PAYEES)) % NORMAL_ACCOUNTS;
        return transfer(FIRST_NORMAL + sender, FIRST_NORMAL + receiver, 100L * random.nextInt(1, 21));
    }

    private static TransferRequest transfer(long from, long to, long amount) {
        return new TransferRequest(from, to, BigDecimal.valueOf(amount), TransactionType.TRANSFER);
    }

    private static TransferRequest withdrawal(long from, long amount) {
        return new TransferRequest(from, null, BigDecimal.valueOf(amount), TransactionType.WITHDRAWAL);
    }

    @PreDestroy
    void stop() {
        scheduler.shutdownNow();
    }
}
