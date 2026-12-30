package com.muletrace.service;

import com.muletrace.dto.TransferRequest;
import com.muletrace.entity.Account;
import com.muletrace.entity.IdempotencyRecord;
import com.muletrace.entity.Transaction;
import com.muletrace.entity.TransactionStatus;
import com.muletrace.entity.TransactionType;
import com.muletrace.repository.AccountRepository;
import com.muletrace.repository.IdempotencyRecordRepository;
import com.muletrace.repository.TransactionRepository;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Moves the money and saves the transfer in one database transaction.
 * Uses pessimistic row locks (ordered by account id to prevent deadlocks) and optional idempotency keys.
 */
@Service
public class LedgerService {

    private final AccountRepository accounts;
    private final TransactionRepository transactions;
    private final IdempotencyRecordRepository idempotencyKeys;

    public LedgerService(AccountRepository accounts, TransactionRepository transactions,
            IdempotencyRecordRepository idempotencyKeys) {
        this.accounts = accounts;
        this.transactions = transactions;
        this.idempotencyKeys = idempotencyKeys;
    }

    public record RecordResult(Transaction transaction, boolean replayed) {
    }

    @Transactional
    public Transaction record(TransferRequest request) {
        return record(request, null).transaction();
    }

    @Transactional
    public RecordResult record(TransferRequest request, String idempotencyKey) {
        String key = (idempotencyKey == null || idempotencyKey.isBlank()) ? null : idempotencyKey.trim();
        if (key != null) {
            Optional<IdempotencyRecord> existing = idempotencyKeys.findById(key);
            if (existing.isPresent()) {
                Transaction replay = transactions.findById(existing.get().getTransactionId()).orElseThrow();
                return new RecordResult(replay, true);
            }
        }

        boolean withdrawal = request.type() == TransactionType.WITHDRAWAL;
        if (withdrawal != (request.to() == null)) {
            throw new BadRequestException("A transfer needs 'to'; a withdrawal must not have it");
        }
        if (request.from().equals(request.to())) {
            throw new BadRequestException("'from' and 'to' must be different accounts");
        }

        // Lock rows in ascending account-id order to eliminate deadlock risk under concurrency
        Account from;
        Account to;
        if (withdrawal) {
            from = findForUpdate(request.from());
            to = null;
        } else if (request.from() < request.to()) {
            from = findForUpdate(request.from());
            to = findForUpdate(request.to());
        } else {
            to = findForUpdate(request.to());
            from = findForUpdate(request.from());
        }

        TransactionStatus status = TransactionStatus.BLOCKED;
        if (from.canSpend(request.amount())) {
            status = TransactionStatus.COMPLETED;
            from.debit(request.amount());
            if (to != null) {
                to.credit(request.amount());
            }
        }
        Transaction saved = transactions.save(
                new Transaction(request.from(), request.to(), request.amount(), request.type(), status));
        if (key != null) {
            idempotencyKeys.save(new IdempotencyRecord(key, saved.getId()));
        }
        return new RecordResult(saved, false);
    }

    private Account findForUpdate(Long id) {
        return accounts.findByIdForUpdate(id).orElseThrow(() -> new BadRequestException("Unknown account: " + id));
    }
}
