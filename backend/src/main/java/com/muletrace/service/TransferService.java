package com.muletrace.service;

import com.muletrace.dto.TransactionResponse;
import com.muletrace.dto.TransferRequest;
import com.muletrace.entity.Account;
import com.muletrace.entity.Transaction;
import com.muletrace.entity.TransactionStatus;
import com.muletrace.entity.TransactionType;
import com.muletrace.repository.AccountRepository;
import com.muletrace.repository.AllowlistRepository;
import com.muletrace.repository.AuditRepository;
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
    private final CounterService counters;
    private final AllowlistRepository allowlist;
    private final AuditRepository audit;
    private final AccountRepository accounts;
    private final TransactionRepository transactions;

    public TransferService(TransferWorker worker, LedgerService ledger, RiskService riskService,
            CaseService cases, AccountRepository accounts, TransactionRepository transactions,
            AllowlistRepository allowlist, AuditRepository audit, CounterService counters) {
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

    public TransactionResponse transfer(TransferRequest request) {
        return worker.run(() -> process(request));
    }

    /** Only call this on the worker thread. */
    TransactionResponse process(TransferRequest request) {
        // committed here, before the slow model call
        Transaction tx = ledger.record(request);
        if (tx.getStatus() == TransactionStatus.COMPLETED && tx.getType() == TransactionType.TRANSFER) {
            counters.record(tx);
            Risk risk = riskService.assess(tx.getId());
            tx.setRiskScore(risk.score());
            tx = transactions.save(tx);
            if (risk.flagged()) {
                if (allowlist.contains(tx.getFromAccountId())) {
                    audit.add("system", "ALLOWLIST_SKIP",
                            "Transaction " + tx.getId() + " not flagged: the sender is verified");
                } else {
                    cases.flag(tx, risk);
                }
            }
            cases.moneyArrived(tx.getToAccountId());
        }
        return toResponse(tx, names());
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
