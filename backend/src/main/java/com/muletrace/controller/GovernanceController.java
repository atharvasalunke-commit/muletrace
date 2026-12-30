package com.muletrace.controller;

import com.muletrace.config.SecurityConfig;
import com.muletrace.dto.AllowlistRequest;
import com.muletrace.dto.RolloutModeRequest;
import com.muletrace.entity.AllowlistedAccount;
import com.muletrace.entity.AuditLog;
import com.muletrace.entity.ReleaseApprovalRequest;
import com.muletrace.repository.ReleaseApprovalRequestRepository;
import com.muletrace.service.AllowlistService;
import com.muletrace.service.AuditLogService;
import com.muletrace.service.RedisCounterService;
import com.muletrace.service.SettingsService;
import com.muletrace.service.TransferEventConsumer;
import com.muletrace.service.TransferEventPublisher;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Auth identity, rollout modes, allowlists, Maker-Checker queue, immutable audit log & live infra telemetry. */
@RestController
@RequestMapping("/api")
public class GovernanceController {

    private final SettingsService settings;
    private final AllowlistService allowlist;
    private final AuditLogService audit;
    private final ReleaseApprovalRequestRepository releaseRequests;
    private final RedisCounterService redisCounters;
    private final TransferEventPublisher eventPublisher;
    private final TransferEventConsumer eventConsumer;

    public GovernanceController(SettingsService settings, AllowlistService allowlist, AuditLogService audit,
            ReleaseApprovalRequestRepository releaseRequests, RedisCounterService redisCounters,
            TransferEventPublisher eventPublisher, TransferEventConsumer eventConsumer) {
        this.settings = settings;
        this.allowlist = allowlist;
        this.audit = audit;
        this.releaseRequests = releaseRequests;
        this.redisCounters = redisCounters;
        this.eventPublisher = eventPublisher;
        this.eventConsumer = eventConsumer;
    }

    @GetMapping("/auth/me")
    public Map<String, Object> me(Authentication auth) {
        List<String> roles = auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .toList();
        return Map.of("username", auth.getName(), "roles", roles);
    }

    @GetMapping("/settings/rollout-mode")
    public Map<String, String> getRolloutMode() {
        return Map.of("mode", settings.rolloutMode().name());
    }

    @PutMapping("/settings/rollout-mode")
    public Map<String, String> setRolloutMode(@Valid @RequestBody RolloutModeRequest request) {
        return Map.of("mode", settings.setRolloutMode(request.mode(), SecurityConfig.currentActor()).name());
    }

    @GetMapping("/allowlist")
    public List<AllowlistedAccount> listAllowlist() {
        return allowlist.list();
    }

    @PostMapping("/allowlist")
    public AllowlistedAccount addAllowlist(@Valid @RequestBody AllowlistRequest request) {
        return allowlist.add(request.accountId(), request.reason(), SecurityConfig.currentActor());
    }

    @DeleteMapping("/allowlist/{accountId}")
    public Map<String, String> removeAllowlist(@PathVariable long accountId) {
        allowlist.remove(accountId, SecurityConfig.currentActor());
        return Map.of("status", "REMOVED");
    }

    @GetMapping("/release-requests")
    public List<ReleaseApprovalRequest> listReleaseRequests() {
        return releaseRequests.findAllByOrderByIdDesc();
    }

    @GetMapping("/audit-logs")
    public List<AuditLog> listAuditLogs() {
        return audit.recent();
    }

    @GetMapping("/accounts/{id}/redis-metrics")
    public Map<String, Object> redisMetrics(@PathVariable long id) {
        return redisCounters.metrics(id);
    }

    @GetMapping("/system/status")
    public Map<String, Object> systemStatus() {
        return Map.of(
                "rolloutMode", settings.rolloutMode().name(),
                "redisStatus", redisCounters.ping(),
                "kafkaEnabled", eventPublisher.isEnabled(),
                "kafkaTopic", eventPublisher.getTopic(),
                "kafkaConsumedCount", eventConsumer.consumedCount());
    }
}
