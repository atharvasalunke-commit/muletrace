package com.muletrace.service;

import com.muletrace.dto.AllowlistEntry;
import com.muletrace.entity.CaseStatus;
import com.muletrace.repository.AccountRepository;
import com.muletrace.repository.AllowlistRepository;
import com.muletrace.repository.AuditRepository;
import com.muletrace.repository.FraudCaseRepository;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AllowlistService {

    private final AllowlistRepository allowlist;
    private final AccountRepository accounts;
    private final AuditRepository audit;
    private final FraudCaseRepository fraudCases;
    private final CaseService cases;

    public AllowlistService(AllowlistRepository allowlist, AccountRepository accounts, AuditRepository audit,
            FraudCaseRepository fraudCases, CaseService cases) {
        this.fraudCases = fraudCases;
        this.cases = cases;
        this.allowlist = allowlist;
        this.accounts = accounts;
        this.audit = audit;
    }

    public List<AllowlistEntry> all(Space space) {
        return allowlist.all(space.start(), space.end());
    }

    /** A trusted account cannot stay a suspect, so its open case is closed as a false alarm. */
    @Transactional
    public void add(Space space, long accountId, String reason, String by) {
        if (!space.contains(accountId) || !accounts.existsById(accountId)) {
            throw new BadRequestException("Unknown account: " + accountId);
        }
        allowlist.save(accountId, reason, by);
        audit.add(space.start(), by, "ALLOWLIST_ADD", "Account " + accountId + " verified: " + reason);
        fraudCases.findBySuspectAccountIdAndStatus(accountId, CaseStatus.OPEN)
                .forEach(c -> cases.dismiss(c.getId(), by));
    }

    @Transactional
    public void remove(Space space, long accountId, String by) {
        if (!space.contains(accountId) || !allowlist.delete(accountId)) {
            throw new NotFoundException("Account " + accountId + " is not on the allowlist");
        }
        audit.add(space.start(), by, "ALLOWLIST_REMOVE", "Account " + accountId + " is no longer verified");
    }
}
