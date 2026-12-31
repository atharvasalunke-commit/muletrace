package com.muletrace.service;

import com.muletrace.dto.CaseResponse;
import com.muletrace.dto.ReportResponse;
import com.muletrace.entity.Account;
import com.muletrace.entity.CaseAccount;
import com.muletrace.entity.CaseRole;
import com.muletrace.entity.FraudCase;
import com.muletrace.repository.AccountRepository;
import com.muletrace.repository.CaseAccountRepository;
import com.muletrace.repository.FraudCaseRepository;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Writes the case report from the case data only, with a fixed template. No AI is involved. */
@Service
public class ReportService {

    private static final DateTimeFormatter IST =
            DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a 'IST'", Locale.ENGLISH);

    private final CaseService caseService;
    private final FraudCaseRepository cases;
    private final CaseAccountRepository members;
    private final AccountRepository accounts;

    public ReportService(CaseService caseService, FraudCaseRepository cases, CaseAccountRepository members,
            AccountRepository accounts) {
        this.caseService = caseService;
        this.cases = cases;
        this.members = members;
        this.accounts = accounts;
    }

    @Transactional
    public ReportResponse write(long caseId) {
        Space space = Space.of(caseId);
        CaseResponse data = caseService.get(caseId); // answers 404 for an unknown case
        FraudCase fraudCase = cases.findById(caseId).orElseThrow();
        Map<Long, String> names = accounts.findByIdBetween(space.start(), space.end()).stream()
                .collect(Collectors.toMap(Account::getId, Account::getHolderName));
        String suspect = names.get(fraudCase.getSuspectAccountId());

        StringBuilder text = new StringBuilder();
        text.append("Case #").append(Space.number(caseId)).append(" (").append(data.status()).append(")\n");
        text.append("Flagged on ").append(fraudCase.getCreatedAt().atOffset(ZoneOffset.UTC)
                .atZoneSameInstant(ZoneId.of("Asia/Kolkata")).format(IST)).append("\n\n");
        text.append("Why ").append(suspect).append(" was flagged\n");
        data.reasons().forEach(reason -> text.append("- ").append(reason).append('\n'));

        BigDecimal released = BigDecimal.ZERO;
        StringBuilder people = new StringBuilder();
        for (CaseAccount member : members.findByCaseIdOrderByAccountId(caseId)) {
            people.append("- ").append(names.get(member.getAccountId())).append(", ")
                    .append(member.getRole().name().toLowerCase(Locale.ROOT)).append(": ");
            if (member.getRole() == CaseRole.VICTIM) {
                people.append("not held");
            } else if (member.isReleased()) {
                released = released.add(member.getTaintedAmount());
                people.append(rupees(member.getTaintedAmount())).append(" released");
                if (member.getReleasedBy() != null) {
                    people.append(" by ").append(member.getReleasedBy());
                }
            } else {
                people.append(rupees(member.getHeldAmount())).append(" held");
            }
            people.append('\n');
        }

        text.append("\nTotals\n");
        text.append("- Scam money traced: ").append(rupees(data.sourceAmount())).append('\n');
        text.append("- Held now: ").append(rupees(data.heldAmount())).append('\n');
        text.append("- Withdrawn before the hold: ").append(rupees(data.withdrawnAmount())).append('\n');
        if (released.signum() > 0) {
            text.append("- Released after review: ").append(rupees(released)).append('\n');
        }

        text.append("\nAccounts\n").append(people);

        text.append("\nMoney trail\n");
        for (CaseResponse.Transfer t : data.transfers()) {
            text.append("- ").append(names.get(t.from()))
                    .append(t.to() == null ? " withdrew " : " paid " + names.get(t.to()) + " ")
                    .append(rupees(t.amount())).append('\n');
        }
        text.append("\nAll data is simulated. Written from the case data by a template, not by AI.");

        fraudCase.setReport(text.toString());
        return new ReportResponse(caseId, text.toString());
    }

    private static String rupees(BigDecimal amount) {
        return "\u20B9" + NumberFormat.getNumberInstance(Locale.of("en", "IN")).format(amount);
    }
}
