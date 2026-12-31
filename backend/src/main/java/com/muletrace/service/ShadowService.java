package com.muletrace.service;

import com.muletrace.dto.CaseResponse;
import com.muletrace.dto.ShadowAlert;
import com.muletrace.entity.Account;
import com.muletrace.entity.CaseRole;
import com.muletrace.entity.Transaction;
import com.muletrace.entity.TransactionStatus;
import com.muletrace.repository.AccountRepository;
import com.muletrace.repository.AllowlistRepository;
import com.muletrace.repository.CaseAccountRepository;
import com.muletrace.repository.FeatureRepository;
import com.muletrace.repository.TransactionRepository;
import java.math.BigDecimal;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Works out what shadow mode would have held. It only reads, so it can never hold anything. */
@Service
public class ShadowService {

    private final TransactionRepository transactions;
    private final CaseAccountRepository members;
    private final AllowlistRepository allowlist;
    private final AccountRepository accounts;
    private final FeatureRepository features;
    private final CaseService cases;

    public ShadowService(TransactionRepository transactions, CaseAccountRepository members,
            AllowlistRepository allowlist, AccountRepository accounts, FeatureRepository features,
            CaseService cases) {
        this.transactions = transactions;
        this.members = members;
        this.allowlist = allowlist;
        this.accounts = accounts;
        this.features = features;
        this.cases = cases;
    }

    /** One alert per suspect, newest first. A suspect with a real case is not repeated here. */
    public List<ShadowAlert> alerts(Space space) {
        Map<Long, Transaction> first = new LinkedHashMap<>();
        transactions.findByFromAccountIdBetweenAndRiskScoreGreaterThanEqualOrderByIdAsc(
                space.start(), space.end(), Risk.CUT_OFF).forEach(t -> first.putIfAbsent(t.getFromAccountId(), t));
        if (first.isEmpty()) {
            return List.of();
        }
        first.keySet().removeAll(members.accountsInCases(space.start(), space.end()));
        first.keySet().removeIf(allowlist::contains);
        if (first.isEmpty()) {
            return List.of();
        }
        Map<Long, String> names = accounts.findByIdBetween(space.start(), space.end()).stream()
                .collect(Collectors.toMap(Account::getId, Account::getHolderName));
        return first.values().stream()
                .sorted(Comparator.comparing(Transaction::getId).reversed())
                .map(t -> alert(t, names))
                .toList();
    }

    private ShadowAlert alert(Transaction trigger, Map<Long, String> names) {
        long suspect = trigger.getFromAccountId();
        Risk risk = RiskService.rule(features.compute(trigger.getId()));
        Tracer.Trace trace = cases.preview(trigger, risk);
        List<ShadowAlert.Member> people = trace.taint().entrySet().stream()
                .map(e -> {
                    boolean victim = trace.victims().contains(e.getKey());
                    CaseRole role = victim ? CaseRole.VICTIM
                            : e.getKey() == suspect ? CaseRole.SUSPECT : CaseRole.MULE;
                    return new ShadowAlert.Member(e.getKey(), names.get(e.getKey()), role,
                            victim ? BigDecimal.ZERO : e.getValue());
                })
                .sorted(Comparator.comparing(ShadowAlert.Member::role))
                .toList();
        List<CaseResponse.Transfer> moves = trace.carried().stream()
                .map(t -> new CaseResponse.Transfer(t.getId(), t.getFromAccountId(), t.getToAccountId(),
                        t.getAmount(), t.getType(), t.getStatus()))
                .toList();
        BigDecimal after = transactions.findByFromAccountIdAndStatusAndIdGreaterThan(
                        suspect, TransactionStatus.COMPLETED, trigger.getId()).stream()
                .map(Transaction::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new ShadowAlert(trigger.getId(), suspect, names.get(suspect), risk.score(), risk.reasons(),
                trace.source(), trace.held(), trace.withdrawn(), after,
                trigger.getCreatedAt().toInstant(ZoneOffset.UTC), people, moves);
    }
}
