package com.muletrace.service;

import com.muletrace.dto.TransferRequest;
import com.muletrace.entity.TransactionType;
import com.muletrace.repository.TransactionRepository;
import jakarta.annotation.PreDestroy;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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
    // about 25 minutes, so that traffic nobody is watching does not run for ever
    private static final int MAX_NORMAL = 1000;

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
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(8);

    private final boolean randomAmounts;
    private final Map<Space, Run> runs = new ConcurrentHashMap<>();

    /** What is playing in one space. Lock it before changing it. */
    private static class Run {
        private ScheduledFuture<?> traffic;
        private boolean scamRunning;
        private BigDecimal lastScale = BigDecimal.ONE;
        // goes up on every reset, so steps queued before the reset are dropped
        private volatile int generation;
        // when the data was last replaced, so that open dashboards know to start again
        private volatile long resetAt = System.currentTimeMillis();
    }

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

    private Run run(Space space) {
        return runs.computeIfAbsent(space, s -> new Run());
    }

    public void start(Space space) {
        Run run = run(space);
        synchronized (run) {
            if (run.traffic != null) {
                return;
            }
            int current = run.generation;
            AtomicInteger sent = new AtomicInteger();
            run.traffic = scheduler.scheduleWithFixedDelay(() -> {
                if (sent.incrementAndGet() > MAX_NORMAL) {
                    stopTraffic(run, current);
                } else {
                    step(in(space, randomTransfer()), run, current);
                }
            }, 0, Math.max(stepMillis, 100), TimeUnit.MILLISECONDS);
        }
    }

    private static void stopTraffic(Run run, int current) {
        synchronized (run) {
            if (run.generation == current && run.traffic != null) {
                run.traffic.cancel(false);
                run.traffic = null;
            }
        }
    }

    /** Each call plays the next scam, on its own accounts, so each one makes its own case. */
    public void scam(Space space) {
        Run run = run(space);
        synchronized (run) {
            if (run.scamRunning) {
                throw new ConflictException("A scam is still running. Wait for it to finish.");
            }
            // every scam starts with its victim paying the suspect, so that payment shows it has run
            Script next = SCAMS.stream()
                    .filter(scam -> !transactions.existsByFromAccountIdAndToAccountId(
                            space.id(scam.steps().getFirst().from()), space.id(scam.steps().getFirst().to())))
                    .findFirst()
                    .orElseThrow(() -> new ConflictException(
                            "All " + SCAMS.size() + " scams have run. Reset first."));
            run.scamRunning = true;
            int current = run.generation;
            BigDecimal scale = nextScale(run);
            List<TransferRequest> steps = next.steps().stream()
                    .map(s -> new TransferRequest(s.from(), s.to(), s.amount().multiply(scale), s.type()))
                    .map(s -> in(space, s))
                    .toList();
            scheduler.execute(() -> runScam(steps, run, current));
        }
    }

    /** The same payment, between this space's own copies of the sample accounts. */
    private static TransferRequest in(Space space, TransferRequest sample) {
        return new TransferRequest(space.id(sample.from()), sample.to() == null ? null : space.id(sample.to()),
                sample.amount(), sample.type());
    }

    /** Never the same as the run before, so the amounts on screen always change. */
    private BigDecimal nextScale(Run run) {
        if (randomAmounts) {
            List<BigDecimal> others = SCALES.stream().filter(s -> !s.equals(run.lastScale)).toList();
            run.lastScale = others.get(ThreadLocalRandom.current().nextInt(others.size()));
        }
        return run.lastScale;
    }

    /** Changes on every reset, so that work started before one knows to stop. */
    int generation(Space space) {
        return run(space).generation;
    }

    public long resetAt(Space space) {
        return run(space).resetAt;
    }

    public void reset(Space space) {
        Run run = run(space);
        synchronized (run) {
            run.generation++;
            if (run.traffic != null) {
                run.traffic.cancel(false);
                run.traffic = null;
            }
            worker.run(() -> {
                seed.reset(space);
                counters.clear(space);
                return null;
            });
            run.scamRunning = false;
            run.resetAt = System.currentTimeMillis();
        }
    }

    private void runScam(List<TransferRequest> steps, Run run, int current) {
        try {
            play(steps, run, current);
        } finally {
            synchronized (run) {
                if (current == run.generation) {
                    run.scamRunning = false;
                }
            }
        }
    }

    private void play(List<TransferRequest> script, Run run, int current) {
        for (TransferRequest request : script) {
            step(request, run, current);
            try {
                Thread.sleep(stepMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void step(TransferRequest request, Run run, int expected) {
        try {
            worker.run(() -> expected == run.generation ? transfers.process(request) : null);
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
