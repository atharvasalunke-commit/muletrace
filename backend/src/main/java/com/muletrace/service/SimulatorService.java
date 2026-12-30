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

    private final TransferWorker worker;
    private final TransferService transfers;
    private final SeedService seed;
    private final CounterService counters;
    private final TransactionRepository transactions;
    private final long stepMillis;
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2);

    private ScheduledFuture<?> traffic;
    private boolean scamStarted;
    // goes up on every reset, so steps queued before the reset are dropped
    private volatile int generation;

    public SimulatorService(TransferWorker worker, TransferService transfers, SeedService seed,
            TransactionRepository transactions, @Value("${muletrace.simulator.step-delay}") Duration stepDelay,
            CounterService counters) {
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

    public synchronized void scam() {
        if (scamStarted || transactions.existsByFromAccountIdAndToAccountId(1L, 2L)) {
            throw new ConflictException("The scam has already run. Reset first.");
        }
        scamStarted = true;
        int current = generation;
        scheduler.execute(() -> runScam(current));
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
        scamStarted = false;
    }

    private void runScam(int current) {
        List<TransferRequest> script = List.of(
                transfer(1, 2, 50_000),
                transfer(2, 3, 8_000),
                transfer(2, 4, 8_000),
                transfer(2, 5, 8_000),
                new TransferRequest(3L, null, BigDecimal.valueOf(8_000), TransactionType.WITHDRAWAL),
                transfer(2, 6, 8_000),
                transfer(2, 7, 8_000));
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

    @PreDestroy
    void stop() {
        scheduler.shutdownNow();
    }
}
