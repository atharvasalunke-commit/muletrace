package com.muletrace.service;

import com.muletrace.dto.TransactionResponse;
import com.muletrace.dto.TransferRequest;
import com.muletrace.entity.Account;
import com.muletrace.entity.Transaction;
import com.muletrace.entity.TransactionStatus;
import com.muletrace.entity.TransactionType;
import com.muletrace.repository.AccountRepository;
import com.muletrace.repository.TransactionRepository;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

@Service
public class TransferService {

    private final TransferWorker worker;
    private final LedgerService ledger;
    private final RiskService riskService;
    private final CaseService cases;
    private final AllowlistService allowlist;
    private final AuditLogService audit;
    private final RedisCounterService redisCounters;
    private final TransferEventPublisher eventPublisher;
    private final AccountRepository accounts;
    private final TransactionRepository transactions;

    public TransferService(TransferWorker worker, LedgerService ledger, RiskService riskService,
            CaseService cases, AllowlistService allowlist, AuditLogService audit,
            RedisCounterService redisCounters, TransferEventPublisher eventPublisher,
            AccountRepository accounts, TransactionRepository transactions) {
        this.cases = cases;
        this.worker = worker;
        this.ledger = ledger;
        this.riskService = riskService;
        this.allowlist = allowlist;
        this.audit = audit;
        this.redisCounters = redisCounters;
        this.eventPublisher = eventPublisher;
        this.accounts = accounts;
        this.transactions = transactions;
    }

    public TransactionResponse transfer(TransferRequest request) {
        return transfer(request, null);
    }

    public TransactionResponse transfer(TransferRequest request, String idempotencyKey) {
        return worker.run(() -> process(request, idempotencyKey));
    }

    /** Only call this on the worker thread. */
    TransactionResponse process(TransferRequest request) {
        return process(request, null);
    }

    /** Only call this on the worker thread. */
    TransactionResponse process(TransferRequest request, String idempotencyKey) {
        // committed here (with row locks + idempotency key), before slow external calls
        LedgerService.RecordResult recorded = ledger.record(request, idempotencyKey);
        Transaction tx = recorded.transaction();
        if (recorded.replayed()) {
            return toResponse(tx, names());
        }

        if (tx.getStatus() == TransactionStatus.COMPLETED && tx.getType() == TransactionType.TRANSFER) {
            Risk risk = riskService.assess(tx.getId());
            tx.setRiskScore(risk.score());
            tx = transactions.save(tx);
            if (risk.flagged()) {
                if (allowlist.isAllowlisted(tx.getFromAccountId())) {
                    audit.record("ALLOWLIST_SKIP", "system", null, tx.getFromAccountId(),
                            "Skipped alert on allowlisted account #" + tx.getFromAccountId()
                                    + " (tx #" + tx.getId() + ", score " + risk.score() + ")");
                } else {
                    cases.flag(tx, risk);
                }
            }
            cases.moneyArrived(tx.getToAccountId());
        }

        TransactionResponse response = toResponse(tx, names());
        redisCounters.record(tx);
        eventPublisher.publish(response);
        return response;
    }

    public List<TransactionResponse> after(long afterId) {
        Map<Long, String> names = names();
        return transactions.findTop500ByIdGreaterThanOrderByIdAsc(afterId).stream()
                .map(tx -> toResponse(tx, names))
                .toList();
    }

    private Map<Long, String> names() {
        return accounts.findAll().stream().collect(Collectors.toMap(Account::getId, Account::getHolderName));
    }

    private static TransactionResponse toResponse(Transaction tx, Map<Long, String> names) {
        Long to = tx.getToAccountId();
        return new TransactionResponse(tx.getId(), tx.getFromAccountId(), names.get(tx.getFromAccountId()),
                to, to == null ? null : names.get(to), tx.getAmount(), tx.getType(), tx.getStatus(),
                tx.getRiskScore(), tx.getCreatedAt().toInstant(ZoneOffset.UTC));
    }
}
