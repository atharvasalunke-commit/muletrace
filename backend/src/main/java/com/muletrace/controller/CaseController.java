package com.muletrace.controller;

import com.muletrace.dto.CaseResponse;
import com.muletrace.dto.CaseSummary;
import com.muletrace.dto.ReleaseRequest;
import com.muletrace.dto.ReportResponse;
import com.muletrace.service.CaseService;
import com.muletrace.service.ReportService;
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
@RequestMapping("/api/cases")
public class CaseController {

    private final CaseService cases;
    private final TransferWorker worker;
    private final ReportService reports;

    public CaseController(CaseService cases, TransferWorker worker, ReportService reports) {
        this.reports = reports;
        this.cases = cases;
        this.worker = worker;
    }

    @GetMapping
    public List<CaseSummary> list() {
        return cases.list();
    }

    @GetMapping("/{id}")
    public CaseResponse get(@PathVariable long id) {
        return cases.get(id);
    }

    @PostMapping("/{id}/release")
    public CaseResponse release(@PathVariable long id, @Valid @RequestBody ReleaseRequest request, Principal user) {
        String name = user.getName();
        return worker.run(() -> cases.release(id, request.accountId(), name));
    }

    @PostMapping("/{id}/report")
    public ReportResponse report(@PathVariable long id) {
        return worker.run(() -> reports.write(id));
    }

    @PostMapping("/{id}/dismiss")
    public CaseResponse dismiss(@PathVariable long id, Principal user) {
        String name = user.getName();
        return worker.run(() -> cases.dismiss(id, name));
    }
}
