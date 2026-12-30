package com.muletrace.service;

import com.muletrace.dto.CaseResponse;
import com.muletrace.dto.CaseSummary;
import com.muletrace.entity.Account;
import com.muletrace.entity.CaseAccount;
import com.muletrace.entity.CaseAccountId;
import com.muletrace.entity.CaseRole;
import com.muletrace.entity.CaseStatus;
import com.muletrace.entity.FraudCase;
import com.muletrace.entity.Transaction;
import com.muletrace.entity.TransactionStatus;
import com.muletrace.repository.AccountRepository;
import com.muletrace.repository.AuditRepository;
import com.muletrace.repository.CaseAccountRepository;
import com.muletrace.repository.FraudCaseRepository;
import com.muletrace.repository.TransactionRepository;
import java.math.BigDecimal;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Opens cases, freezes and holds. Changes are only made from the transfer worker thread. */
@Service
public class CaseService {

    private final FraudCaseRepository cases;
    private final CaseAccountRepository members;
    private final AccountRepository accounts;
    private final TransactionRepository transactions;
    private final AuditRepository audit;

    public CaseService(FraudCaseRepository cases, CaseAccountRepository members, AccountRepository accounts,
            TransactionRepository transactions, AuditRepository audit) {
        this.audit = audit;
        this.cases = cases;
        this.members = members;
        this.accounts = accounts;
        this.transactions = transactions;
    }

    /**
     * A flagged account that is already a suspect or mule in an open case updates that case.
     * So does one released in the last 24 hours, so that it is not frozen again.
     */
    @Transactional
    public void flag(Transaction trigger, Risk risk) {
        List<FraudCase> open = cases.findForAlert(trigger.getFromAccountId(),
                List.of(CaseRole.SUSPECT, CaseRole.MULE), CaseStatus.OPEN, trigger.getCreatedAt().minusHours(24));
        boolean isNew = open.isEmpty();
        FraudCase fraudCase = isNew
                ? cases.save(new FraudCase(trigger, risk.score(), risk.reasons()))
                : open.getFirst();
        apply(fraudCase);
        if (isNew) {
            audit.add("system", "CASE_OPENED",
                    "Case " + fraudCase.getId() + " on account " + trigger.getFromAccountId());
        }
    }

    /** What flag() would trace, without saving, freezing or holding anything. */
    public Tracer.Trace preview(Transaction trigger, Risk risk) {
        return trace(new FraudCase(trigger, risk.score(), risk.reasons()));
    }

    /** A false alarm: releases every account in the case at once. */
    @Transactional
    public CaseResponse dismiss(long caseId, String by) {
        cases.findById(caseId).orElseThrow(() -> new NotFoundException("Unknown case: " + caseId));
        for (CaseAccount member : members.findByCaseIdOrderByAccountId(caseId)) {
            if (member.getRole() != CaseRole.VICTIM && !member.isReleased()) {
                release(caseId, member.getAccountId(), by);
            }
        }
        audit.add(by, "FALSE_ALARM", "Case " + caseId + " dismissed, every account released");
        return get(caseId);
    }

    /** More money sent to a frozen suspect is traced too. */
    @Transactional
    public void moneyArrived(Long accountId) {
        cases.findBySuspectAccountIdAndStatus(accountId, CaseStatus.OPEN).forEach(this::apply);
    }

    private void apply(FraudCase fraudCase) {
        long suspect = fraudCase.getSuspectAccountId();
        Tracer.Trace trace = trace(fraudCase);
        BigDecimal totalHeld = BigDecimal.ZERO;
        for (var entry : trace.taint().entrySet()) {
            long accountId = entry.getKey();
            CaseRole role = accountId == suspect ? CaseRole.SUSPECT
                    : trace.victims().contains(accountId) ? CaseRole.VICTIM : CaseRole.MULE;
            BigDecimal traced = role == CaseRole.VICTIM ? BigDecimal.ZERO : entry.getValue();
            CaseAccount member = members.findById(new CaseAccountId(fraudCase.getId(), accountId))
                    .orElseGet(() -> new CaseAccount(fraudCase.getId(), accountId, role, entry.getValue(), traced));
            member.retraced(role, entry.getValue(), traced);
            BigDecimal held = members.save(member).getHeldAmount();
            totalHeld = totalHeld.add(held);
        }
        fraudCase.totals(trace.source(), totalHeld, trace.withdrawn());
        cases.save(fraudCase);
        members.flush();

        for (CaseAccount member : members.findByCaseIdOrderByAccountId(fraudCase.getId())) {
            if (member.getRole() == CaseRole.VICTIM) {
                continue;
            }
            Account account = accounts.findById(member.getAccountId()).orElseThrow();
            account.hold(members.totalHeld(member.getAccountId(), CaseStatus.OPEN));
            if (member.getRole() == CaseRole.SUSPECT && !member.isReleased()) {
                account.freeze();
            }
        }
    }

    private Tracer.Trace trace(FraudCase fraudCase) {
        List<Transaction> completed = transactions.findByStatusAndCreatedAtGreaterThanEqualOrderByIdAsc(
                TransactionStatus.COMPLETED, fraudCase.getCreatedAt().minusHours(24));
        return Tracer.trace(completed, fraudCase.getSuspectAccountId(), fraudCase.getTriggerTransactionId());
    }

    public List<CaseSummary> list() {
        return cases.findAllByOrderByIdDesc().stream()
                .map(c -> new CaseSummary(c.getId(), c.getStatus(), c.getRiskScore(), c.getSuspectAccountId(),
                        accounts.findById(c.getSuspectAccountId()).orElseThrow().getHolderName(),
                        c.getSourceAmount(), c.getHeldAmount(), c.getWithdrawnAmount(),
                        c.getCreatedAt().toInstant(ZoneOffset.UTC)))
                .toList();
    }

    @Transactional
    public CaseResponse release(long caseId, long accountId, String releasedBy) {
        FraudCase c = cases.findById(caseId).orElseThrow(() -> new NotFoundException("Unknown case: " + caseId));
        CaseAccount member = members.findById(new CaseAccountId(caseId, accountId))
                .orElseThrow(() -> new NotFoundException("Account " + accountId + " is not in case " + caseId));
        if (member.getRole() == CaseRole.VICTIM) {
            throw new BadRequestException("Cannot release a victim account");
        }

        member.releaseHold(releasedBy);
        audit.add(releasedBy, "RELEASE", "Case " + caseId + ", account " + accountId);
        members.saveAndFlush(member);

        BigDecimal remainingHeld = members.findByCaseIdOrderByAccountId(caseId).stream()
                .map(CaseAccount::getHeldAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        c.updateHeld(remainingHeld);
        cases.saveAndFlush(c);

        Account account = accounts.findById(accountId).orElseThrow();
        account.hold(members.totalHeld(accountId, CaseStatus.OPEN));
        if (member.getRole() == CaseRole.SUSPECT) {
            boolean suspectInOtherOpenCase = cases.findBySuspectAccountIdAndStatus(accountId, CaseStatus.OPEN)
                    .stream()
                    .anyMatch(other -> !other.getId().equals(caseId));
            if (!suspectInOtherOpenCase) {
                account.unfreeze();
            }
        }
        accounts.saveAndFlush(account);

        return get(caseId);
    }

    @Transactional(readOnly = true)
    public CaseResponse get(long id) {
        FraudCase c = cases.findById(id).orElseThrow(() -> new NotFoundException("Unknown case: " + id));
        // victim first, then the suspect, then the mules
        List<CaseResponse.Member> people = members.findByCaseIdOrderByAccountId(id).stream()
                .sorted(Comparator.comparing(CaseAccount::getRole))
                .map(m -> {
                    Account a = accounts.findById(m.getAccountId()).orElseThrow();
                    return new CaseResponse.Member(a.getId(), a.getHolderName(), m.getRole(), a.getStatus(),
                            m.getHeldAmount());
                })
                .toList();
        List<CaseResponse.Transfer> moves = trace(c).carried().stream()
                .map(t -> new CaseResponse.Transfer(t.getId(), t.getFromAccountId(), t.getToAccountId(),
                        t.getAmount(), t.getType(), t.getStatus()))
                .toList();
        return new CaseResponse(c.getId(), c.getStatus(), c.getRiskScore(), c.getReasons(), c.getSourceAmount(),
                c.getHeldAmount(), c.getWithdrawnAmount(), people, moves);
    }
}
