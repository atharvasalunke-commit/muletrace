package com.muletrace.controller;

import com.muletrace.dto.CaseResponse;
import com.muletrace.dto.CaseSummary;
import com.muletrace.dto.ReleaseRequest;
import com.muletrace.dto.ReportResponse;
import com.muletrace.dto.ShadowAlert;
import com.muletrace.service.CaseService;
import com.muletrace.service.ReportService;
import com.muletrace.service.ShadowService;
import com.muletrace.service.SpaceService;
import com.muletrace.service.TransferWorker;
import jakarta.validation.Valid;
import java.security.Principal;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class CaseController {

    private final CaseService cases;
    private final TransferWorker worker;
    private final ReportService reports;
    private final SpaceService spaces;
    private final ShadowService shadow;

    public CaseController(CaseService cases, TransferWorker worker, ReportService reports,
            SpaceService spaces, ShadowService shadow) {
        this.shadow = shadow;
        this.spaces = spaces;
        this.reports = reports;
        this.cases = cases;
        this.worker = worker;
    }

    @GetMapping("/cases")
    public List<CaseSummary> list(Principal user) {
        return cases.list(spaces.of(user));
    }

    /** What Auto hold would have frozen and held. Empty unless something was flagged in shadow mode. */
    @GetMapping("/shadow")
    public List<ShadowAlert> shadow(Principal user) {
        return shadow.alerts(spaces.of(user));
    }

    @GetMapping("/cases/{id}")
    public CaseResponse get(@PathVariable long id, Principal user) {
        spaces.checkCase(user, id);
        return cases.get(id);
    }

    @PostMapping("/cases/{id}/release")
    public CaseResponse release(@PathVariable long id, @Valid @RequestBody ReleaseRequest request, Principal user) {
        spaces.checkCase(user, id);
        String name = user.getName();
        return worker.run(() -> cases.release(id, request.accountId(), name));
    }

    @PostMapping("/cases/{id}/report")
    public ReportResponse report(@PathVariable long id, Principal user) {
        spaces.checkCase(user, id);
        return worker.run(() -> reports.write(id));
    }

    @PostMapping("/cases/{id}/dismiss")
    public CaseResponse dismiss(@PathVariable long id, Principal user) {
        spaces.checkCase(user, id);
        String name = user.getName();
        return worker.run(() -> cases.dismiss(id, name));
    }
}
