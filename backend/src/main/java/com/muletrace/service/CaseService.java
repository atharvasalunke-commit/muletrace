package com.muletrace.service;

import com.muletrace.dto.CaseResponse;
import com.muletrace.dto.CaseSummary;
import com.muletrace.entity.Account;
import com.muletrace.entity.CaseAccount;
import com.muletrace.entity.CaseAccountId;
import com.muletrace.entity.CaseRole;
import com.muletrace.entity.CaseStatus;
import com.muletrace.entity.FraudCase;
import com.muletrace.entity.ReleaseApprovalRequest;
import com.muletrace.entity.ReleaseRequestStatus;
import com.muletrace.entity.RolloutMode;
import com.muletrace.entity.Transaction;
import com.muletrace.entity.TransactionStatus;
import com.muletrace.repository.AccountRepository;
import com.muletrace.repository.CaseAccountRepository;
import com.muletrace.repository.FraudCaseRepository;
import com.muletrace.repository.ReleaseApprovalRequestRepository;
import com.muletrace.repository.TransactionRepository;
import java.math.BigDecimal;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Opens cases, enforces 3-step rollout modes (SHADOW / COPILOT / AUTO_HOLD), applies partial holds,
 * runs Maker-Checker release approvals, and writes immutable audit logs.
 */
@Service
public class CaseService {

    private final FraudCaseRepository cases;
    private final CaseAccountRepository members;
    private final AccountRepository accounts;
    private final TransactionRepository transactions;
    private final ReleaseApprovalRequestRepository releaseRequests;
    private final SettingsService settings;
    private final AuditLogService audit;

    public CaseService(FraudCaseRepository cases, CaseAccountRepository members, AccountRepository accounts,
            TransactionRepository transactions, ReleaseApprovalRequestRepository releaseRequests,
            SettingsService settings, AuditLogService audit) {
        this.cases = cases;
        this.members = members;
        this.accounts = accounts;
        this.transactions = transactions;
        this.releaseRequests = releaseRequests;
        this.settings = settings;
        this.audit = audit;
    }

    /**
     * A flagged account that is already a suspect or mule in an open case updates that case.
     * So does one released in the last 24 hours, so that it is not frozen again.
     */
    @Transactional
    public void flag(Transaction trigger, Risk risk) {
        RolloutMode mode = settings.rolloutMode();
        List<FraudCase> existing = cases.findForAlert(trigger.getFromAccountId(),
                List.of(CaseRole.SUSPECT, CaseRole.MULE), CaseStatus.OPEN, trigger.getCreatedAt().minusHours(24));
        boolean isNew = existing.isEmpty();
        FraudCase fraudCase;
        if (isNew) {
            fraudCase = new FraudCase(trigger, risk.score(), risk.reasons());
            if (mode == RolloutMode.SHADOW) {
                fraudCase.setStatus(CaseStatus.SHADOW_ALERT);
            } else if (mode == RolloutMode.COPILOT) {
                fraudCase.setStatus(CaseStatus.PENDING_APPROVAL);
            }
            fraudCase = cases.save(fraudCase);
        } else {
            fraudCase = existing.getFirst();
        }

        boolean enforceHolds = fraudCase.getStatus() == CaseStatus.OPEN;
        apply(fraudCase, enforceHolds);

        if (isNew) {
            String event = switch (mode) {
                case SHADOW -> "SHADOW_ALERT";
                case COPILOT -> "COPILOT_PENDING";
                case AUTO_HOLD -> "AUTO_HOLD_APPLIED";
            };
            audit.record(event, "system", fraudCase.getId(), trigger.getFromAccountId(),
                    "Flagged tx #" + trigger.getId() + " (score " + risk.score() + ") in " + mode + " mode");
        }
    }

    /** More money sent to a frozen suspect is traced too (only OPEN enforced cases). */
    @Transactional
    public void moneyArrived(Long accountId) {
        cases.findBySuspectAccountIdAndStatus(accountId, CaseStatus.OPEN)
                .forEach(c -> apply(c, true));
    }

    /** Analyst approves holding funds for a COPILOT (PENDING_APPROVAL) or SHADOW_ALERT case. */
    @Transactional
    public CaseResponse approveHold(long caseId, String actor) {
        FraudCase fraudCase = cases.findById(caseId)
                .orElseThrow(() -> new NotFoundException("Unknown case: " + caseId));
        if (fraudCase.getStatus() == CaseStatus.OPEN) {
            return get(caseId);
        }
        if (fraudCase.getStatus() == CaseStatus.CLOSED) {
            throw new BadRequestException("Cannot apply holds on a closed case");
        }
        fraudCase.setStatus(CaseStatus.OPEN);
        cases.saveAndFlush(fraudCase);
        apply(fraudCase, true);
        audit.record("HOLD_APPROVED", actor, caseId, fraudCase.getSuspectAccountId(),
                "Analyst approved freeze and partial holds for case #" + caseId);
        return get(caseId);
    }

    private void apply(FraudCase fraudCase, boolean enforceHolds) {
        long suspect = fraudCase.getSuspectAccountId();
        Tracer.Trace trace = trace(fraudCase);
        BigDecimal totalHeld = BigDecimal.ZERO;
        for (var entry : trace.taint().entrySet()) {
            long accountId = entry.getKey();
            CaseRole role = accountId == suspect ? CaseRole.SUSPECT
                    : trace.victims().contains(accountId) ? CaseRole.VICTIM : CaseRole.MULE;
            boolean released = members.findById(new CaseAccountId(fraudCase.getId(), accountId))
                    .map(CaseAccount::isReleased)
                    .orElse(false);
            BigDecimal held = (!enforceHolds || released || role == CaseRole.VICTIM)
                    ? BigDecimal.ZERO
                    : entry.getValue();
            members.save(new CaseAccount(fraudCase.getId(), accountId, role, entry.getValue(), held, released));
            totalHeld = totalHeld.add(held);
        }
        fraudCase.totals(trace.source(), totalHeld, trace.withdrawn());
        cases.save(fraudCase);
        members.flush();

        if (!enforceHolds) {
            return;
        }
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

    /** Step 1 of Maker-Checker: a MAKER submits a release request for a CHECKER to approve. */
    @Transactional
    public ReleaseApprovalRequest requestRelease(long caseId, long accountId, String reason, String maker) {
        cases.findById(caseId).orElseThrow(() -> new NotFoundException("Unknown case: " + caseId));
        CaseAccount member = members.findById(new CaseAccountId(caseId, accountId))
                .orElseThrow(() -> new NotFoundException("Account " + accountId + " is not in case " + caseId));
        if (member.getRole() == CaseRole.VICTIM) {
            throw new BadRequestException("Cannot release a victim account");
        }
        if (releaseRequests.existsByCaseIdAndAccountIdAndStatus(caseId, accountId, ReleaseRequestStatus.PENDING)) {
            throw new ConflictException("A release request is already pending for account " + accountId);
        }
        String note = (reason == null || reason.isBlank()) ? "Requested from dashboard" : reason.trim();
        ReleaseApprovalRequest saved = releaseRequests.save(
                new ReleaseApprovalRequest(caseId, accountId, maker, note));
        audit.record("RELEASE_REQUESTED", maker, caseId, accountId,
                "Maker requested release for account #" + accountId + " (request #" + saved.getId() + "): " + note);
        return saved;
    }

    /** Step 2 of Maker-Checker: a DIFFERENT officer (CHECKER / ADMIN) approves the release. */
    @Transactional
    public CaseResponse approveReleaseRequest(long caseId, long requestId, String checker) {
        ReleaseApprovalRequest req = releaseRequests.findById(requestId)
                .orElseThrow(() -> new NotFoundException("Unknown release request: " + requestId));
        if (!req.getCaseId().equals(caseId)) {
            throw new NotFoundException("Release request " + requestId + " does not belong to case " + caseId);
        }
        if (req.getStatus() != ReleaseRequestStatus.PENDING) {
            throw new ConflictException("Release request " + requestId + " is already " + req.getStatus());
        }
        if (req.getRequestedBy().equalsIgnoreCase(checker)) {
            throw new BadRequestException("Maker cannot approve their own release request");
        }
        req.approve(checker);
        releaseRequests.saveAndFlush(req);
        audit.record("RELEASE_APPROVED", checker, caseId, req.getAccountId(),
                "Checker approved release request #" + requestId + " originally made by " + req.getRequestedBy());
        return release(caseId, req.getAccountId(), checker);
    }

    @Transactional
    public ReleaseApprovalRequest rejectReleaseRequest(long caseId, long requestId, String checker) {
        ReleaseApprovalRequest req = releaseRequests.findById(requestId)
                .orElseThrow(() -> new NotFoundException("Unknown release request: " + requestId));
        if (!req.getCaseId().equals(caseId)) {
            throw new NotFoundException("Release request " + requestId + " does not belong to case " + caseId);
        }
        if (req.getStatus() != ReleaseRequestStatus.PENDING) {
            throw new ConflictException("Release request " + requestId + " is already " + req.getStatus());
        }
        req.reject(checker);
        ReleaseApprovalRequest saved = releaseRequests.saveAndFlush(req);
        audit.record("RELEASE_REJECTED", checker, caseId, req.getAccountId(),
                "Checker rejected release request #" + requestId + " originally made by " + req.getRequestedBy());
        return saved;
    }

    @Transactional
    public CaseResponse release(long caseId, long accountId) {
        return release(caseId, accountId, "system");
    }

    @Transactional
    public CaseResponse release(long caseId, long accountId, String actor) {
        FraudCase c = cases.findById(caseId).orElseThrow(() -> new NotFoundException("Unknown case: " + caseId));
        CaseAccount member = members.findById(new CaseAccountId(caseId, accountId))
                .orElseThrow(() -> new NotFoundException("Account " + accountId + " is not in case " + caseId));
        if (member.getRole() == CaseRole.VICTIM) {
            throw new BadRequestException("Cannot release a victim account");
        }

        member.releaseHold();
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

        audit.record("HOLD_RELEASED", actor, caseId, accountId,
                "Released hold on account #" + accountId + " (case status: " + c.getStatus() + ")");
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
