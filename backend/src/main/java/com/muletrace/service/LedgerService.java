package com.muletrace.service;

import com.muletrace.dto.TransferRequest;
import com.muletrace.entity.Account;
import com.muletrace.entity.Transaction;
import com.muletrace.entity.TransactionStatus;
import com.muletrace.entity.TransactionType;
import com.muletrace.repository.AccountRepository;
import com.muletrace.repository.IdempotencyRepository;
import com.muletrace.repository.TransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Moves the money and saves the transfer in one database transaction. */
@Service
public class LedgerService {

    private final AccountRepository accounts;
    private final TransactionRepository transactions;

    private final IdempotencyRepository idempotency;

    public LedgerService(AccountRepository accounts, TransactionRepository transactions,
            IdempotencyRepository idempotency) {
        this.idempotency = idempotency;
        this.accounts = accounts;
        this.transactions = transactions;
    }

    @Transactional
    public Transaction record(TransferRequest request, String key) {
        boolean withdrawal = request.type() == TransactionType.WITHDRAWAL;
        if (withdrawal != (request.to() == null)) {
            throw new BadRequestException("A transfer needs 'to'; a withdrawal must not have it");
        }
        if (request.from().equals(request.to())) {
            throw new BadRequestException("'from' and 'to' must be different accounts");
        }
        Account from = find(request.from());
        Account to = withdrawal ? null : find(request.to());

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
            // in the same database transaction as the money, so both happen or neither
            idempotency.save(key, saved.getId());
        }
        return saved;
    }

    private Account find(Long id) {
        return accounts.findById(id).orElseThrow(() -> new BadRequestException("Unknown account: " + id));
    }
}
