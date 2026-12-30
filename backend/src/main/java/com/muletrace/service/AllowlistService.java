package com.muletrace.service;

import com.muletrace.entity.AllowlistedAccount;
import com.muletrace.repository.AccountRepository;
import com.muletrace.repository.AllowlistedAccountRepository;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AllowlistService {

    private final AllowlistedAccountRepository allowlist;
    private final AccountRepository accounts;
    private final AuditLogService audit;

    public AllowlistService(AllowlistedAccountRepository allowlist, AccountRepository accounts, AuditLogService audit) {
        this.allowlist = allowlist;
        this.accounts = accounts;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public boolean isAllowlisted(Long accountId) {
        return allowlist.existsById(accountId);
    }

    @Transactional(readOnly = true)
    public List<AllowlistedAccount> list() {
        return allowlist.findAllByOrderByAccountIdAsc();
    }

    @Transactional
    public AllowlistedAccount add(Long accountId, String reason, String actor) {
        if (!accounts.existsById(accountId)) {
            throw new BadRequestException("Unknown account: " + accountId);
        }
        AllowlistedAccount saved = allowlist.save(new AllowlistedAccount(accountId, reason, actor));
        audit.record("ALLOWLISTED", actor, null, accountId, "Allowlisted account #" + accountId + ": " + reason);
        return saved;
    }

    @Transactional
    public void remove(Long accountId, String actor) {
        if (!allowlist.existsById(accountId)) {
            throw new NotFoundException("Account " + accountId + " is not allowlisted");
        }
        allowlist.deleteById(accountId);
        audit.record("ALLOWLIST_REMOVED", actor, null, accountId, "Removed account #" + accountId + " from allowlist");
    }
}
