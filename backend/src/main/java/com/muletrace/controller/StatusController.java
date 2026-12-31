package com.muletrace.controller;

import com.muletrace.dto.SystemStatus;
import com.muletrace.repository.AccountRepository;
import com.muletrace.repository.FraudCaseRepository;
import com.muletrace.repository.ModelScoreRepository;
import com.muletrace.repository.TransactionRepository;
import com.muletrace.service.CounterService;
import com.muletrace.service.ModelClient;
import com.muletrace.service.SimulatorService;
import com.muletrace.service.Space;
import com.muletrace.service.SpaceService;
import java.security.Principal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** What the database, Redis and the model hold, for the dashboard. */
@RestController
public class StatusController {

    private final AccountRepository accounts;
    private final TransactionRepository transactions;
    private final FraudCaseRepository cases;
    private final CounterService counters;
    private final ModelClient model;
    private final ModelScoreRepository scores;
    private final SimulatorService simulator;
    private final SpaceService spaces;

    public StatusController(AccountRepository accounts, TransactionRepository transactions,
            FraudCaseRepository cases, CounterService counters, ModelClient model, ModelScoreRepository scores,
            SimulatorService simulator,
            SpaceService spaces) {
        this.spaces = spaces;
        this.simulator = simulator;
        this.accounts = accounts;
        this.transactions = transactions;
        this.cases = cases;
        this.counters = counters;
        this.model = model;
        this.scores = scores;
    }

    @GetMapping("/api/status")
    public SystemStatus status(Principal user) {
        Space space = spaces.of(user);
        return new SystemStatus(
                simulator.resetAt(space),
                new SystemStatus.Database(accounts.countByIdBetween(space.start(), space.end()),
                        transactions.countByFromAccountIdBetween(space.start(), space.end()),
                        cases.countByIdBetween(space.start(), space.end())),
                counters.read(space),
                new SystemStatus.Model(model.isUp(), scores.latest(space.start(), space.end())));
    }
}
