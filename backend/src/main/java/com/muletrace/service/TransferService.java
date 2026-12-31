package com.muletrace.service;

import com.muletrace.dto.TransactionResponse;
import com.muletrace.dto.TransferRequest;
import com.muletrace.entity.Account;
import com.muletrace.entity.Mode;
import com.muletrace.entity.Transaction;
import com.muletrace.entity.TransactionStatus;
import com.muletrace.entity.TransactionType;
import com.muletrace.repository.AccountRepository;
import com.muletrace.repository.AllowlistRepository;
import com.muletrace.repository.AuditRepository;
import com.muletrace.repository.IdempotencyRepository;
import com.muletrace.repository.SettingsRepository;
import com.muletrace.repository.TransactionRepository;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

@Service
public class TransferService {

    private final TransferWorker worker;
    private final LedgerService ledger;
    private final RiskService riskService;
    private final CaseService cases;
    private final CounterService counters;
    private final SettingsRepository settings;
    private final IdempotencyRepository idempotency;
    private final AllowlistRepository allowlist;
    private final AuditRepository audit;
    private final AccountRepository accounts;
    private final TransactionRepository transactions;

    public TransferService(TransferWorker worker, LedgerService ledger, RiskService riskService,
            CaseService cases, AccountRepository accounts, TransactionRepository transactions,
            AllowlistRepository allowlist, AuditRepository audit, CounterService counters,
            SettingsRepository settings, IdempotencyRepository idempotency) {
        this.settings = settings;
        this.idempotency = idempotency;
        this.counters = counters;
        this.allowlist = allowlist;
        this.audit = audit;
        this.cases = cases;
        this.worker = worker;
        this.ledger = ledger;
        this.riskService = riskService;
        this.accounts = accounts;
        this.transactions = transactions;
    }

    /** @param givenKey optional; the same key never pays twice */
    public TransactionResponse transfer(TransferRequest request, String givenKey, Space space) {
        if (givenKey != null && givenKey.length() > 100) {
            throw new BadRequestException("Idempotency-Key is longer than 100 characters");
        }
        checkOwn(request.from(), space);
        if (request.to() != null) {
            checkOwn(request.to(), space);
        }
        String key = givenKey == null ? null : space.start() + ":" + givenKey;
        return worker.run(() -> {
            if (key == null) {
                return process(request);
            }
            return idempotency.transactionFor(key)
                    .map(id -> repeat(id, request))
                    .orElseGet(() -> process(request, key));
        });
    }

    private static void checkOwn(long accountId, Space space) {
        if (!space.contains(accountId)) {
            throw new BadRequestException("Unknown account: " + accountId);
        }
    }

    private TransactionResponse repeat(long id, TransferRequest request) {
        Transaction first = transactions.findById(id).orElseThrow();
        boolean same = first.getFromAccountId().equals(request.from())
                && Objects.equals(first.getToAccountId(), request.to())
                && first.getAmount().compareTo(request.amount()) == 0
                && first.getType() == request.type();
        if (!same) {
            throw new ConflictException("This Idempotency-Key was used for a different transfer");
        }
        return toResponse(first, names(first));
    }

    /** Only call this on the worker thread. */
    TransactionResponse process(TransferRequest request) {
        return process(request, null);
    }

    private TransactionResponse process(TransferRequest request, String key) {
        Space space = Space.of(request.from());
        // committed here, before the slow model call
        Transaction tx = ledger.record(request, key);
        if (tx.getStatus() == TransactionStatus.COMPLETED && tx.getType() == TransactionType.TRANSFER) {
            counters.record(tx);
            Risk risk = riskService.assess(tx.getId());
            tx.setRiskScore(risk.score());
            tx = transactions.save(tx);
            if (risk.flagged()) {
                if (allowlist.contains(tx.getFromAccountId())) {
                    audit.add(space.start(), "system", "ALLOWLIST_SKIP",
                            "Transaction " + tx.getId() + " not flagged: the sender is verified");
                } else if (settings.mode(space.start()) == Mode.SHADOW) {
                    Tracer.Trace would = cases.preview(tx, risk);
                    audit.add(space.start(), "system", "SHADOW_ALERT", "Transaction " + tx.getId()
                            + ": would freeze account " + tx.getFromAccountId() + " and hold " + would.held().toPlainString());
                } else {
                    cases.flag(tx, risk);
                }
            }
            cases.moneyArrived(tx.getToAccountId());
        }
        return toResponse(tx, names(tx));
    }

    public List<TransactionResponse> after(long afterId, Space space) {
        List<Transaction> found = transactions.findTop500ByIdGreaterThanAndFromAccountIdBetweenOrderByIdAsc(
                afterId, space.start(), space.end());
        if (found.isEmpty()) {
            return List.of(); // most polls
        }
        Map<Long, String> names = names(space);
        return found.stream()
                .map(tx -> toResponse(tx, names))
                .toList();
    }

    private Map<Long, String> names(Transaction tx) {
        return accounts.findAllById(Stream.of(tx.getFromAccountId(), tx.getToAccountId())
                        .filter(Objects::nonNull).toList()).stream()
                .collect(Collectors.toMap(Account::getId, Account::getHolderName));
    }

    private Map<Long, String> names(Space space) {
        return accounts.findByIdBetween(space.start(), space.end()).stream()
                .collect(Collectors.toMap(Account::getId, Account::getHolderName));
    }

    private static TransactionResponse toResponse(Transaction tx, Map<Long, String> names) {
        Long to = tx.getToAccountId();
        return new TransactionResponse(tx.getId(), tx.getFromAccountId(), names.get(tx.getFromAccountId()),
                to, to == null ? null : names.get(to), tx.getAmount(), tx.getType(), tx.getStatus(),
                tx.getRiskScore(), tx.getCreatedAt().toInstant(ZoneOffset.UTC));
    }
}
