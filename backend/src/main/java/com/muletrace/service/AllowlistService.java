package com.muletrace.service;

import com.muletrace.dto.AllowlistEntry;
import com.muletrace.repository.AccountRepository;
import com.muletrace.repository.AllowlistRepository;
import com.muletrace.repository.AuditRepository;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AllowlistService {

    private final AllowlistRepository allowlist;
    private final AccountRepository accounts;
    private final AuditRepository audit;

    public AllowlistService(AllowlistRepository allowlist, AccountRepository accounts, AuditRepository audit) {
        this.allowlist = allowlist;
        this.accounts = accounts;
        this.audit = audit;
    }

    public List<AllowlistEntry> all() {
        return allowlist.all();
    }

    @Transactional
    public void add(long accountId, String reason, String by) {
        if (!accounts.existsById(accountId)) {
            throw new BadRequestException("Unknown account: " + accountId);
        }
        allowlist.save(accountId, reason, by);
        audit.add(by, "ALLOWLIST_ADD", "Account " + accountId + " verified: " + reason);
    }

    @Transactional
    public void remove(long accountId, String by) {
        if (!allowlist.delete(accountId)) {
            throw new NotFoundException("Account " + accountId + " is not on the allowlist");
        }
        audit.add(by, "ALLOWLIST_REMOVE", "Account " + accountId + " is no longer verified");
    }
}
