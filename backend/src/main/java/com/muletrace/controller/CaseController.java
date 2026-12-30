package com.muletrace.controller;

import com.muletrace.config.SecurityConfig;
import com.muletrace.dto.CaseResponse;
import com.muletrace.dto.CaseSummary;
import com.muletrace.dto.ReleaseApprovalCreateRequest;
import com.muletrace.dto.ReleaseRequest;
import com.muletrace.entity.ReleaseApprovalRequest;
import com.muletrace.service.CaseService;
import com.muletrace.service.TransferWorker;
import jakarta.validation.Valid;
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

    public CaseController(CaseService cases, TransferWorker worker) {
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

    @PostMapping("/{id}/approve-hold")
    public CaseResponse approveHold(@PathVariable long id) {
        String actor = SecurityConfig.currentActor();
        return worker.run(() -> cases.approveHold(id, actor));
    }

    @PostMapping("/{id}/release")
    public CaseResponse release(@PathVariable long id, @Valid @RequestBody ReleaseRequest request) {
        String actor = SecurityConfig.currentActor();
        return worker.run(() -> cases.release(id, request.accountId(), actor));
    }

    @PostMapping("/{id}/release-requests")
    public ReleaseApprovalRequest requestRelease(
            @PathVariable long id, @Valid @RequestBody ReleaseApprovalCreateRequest request) {
        String maker = SecurityConfig.currentActor();
        return worker.run(() -> cases.requestRelease(id, request.accountId(), request.reason(), maker));
    }

    @PostMapping("/{id}/release-requests/{requestId}/approve")
    public CaseResponse approveRelease(@PathVariable long id, @PathVariable long requestId) {
        String checker = SecurityConfig.currentActor();
        return worker.run(() -> cases.approveReleaseRequest(id, requestId, checker));
    }

    @PostMapping("/{id}/release-requests/{requestId}/reject")
    public ReleaseApprovalRequest rejectRelease(@PathVariable long id, @PathVariable long requestId) {
        String checker = SecurityConfig.currentActor();
        return worker.run(() -> cases.rejectReleaseRequest(id, requestId, checker));
    }
}
