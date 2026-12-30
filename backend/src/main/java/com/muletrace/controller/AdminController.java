package com.muletrace.controller;

import com.muletrace.dto.AllowlistEntry;
import com.muletrace.dto.AllowlistRequest;
import com.muletrace.dto.AuditEntry;
import com.muletrace.dto.Counters;
import com.muletrace.dto.ModeSetting;
import com.muletrace.repository.AuditRepository;
import com.muletrace.repository.SettingsRepository;
import com.muletrace.service.AllowlistService;
import com.muletrace.service.CounterService;
import com.muletrace.service.TransferWorker;
import jakarta.validation.Valid;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AdminController {

    private final AllowlistService allowlist;
    private final AuditRepository audit;
    private final TransferWorker worker;
    private final CounterService counters;
    private final SettingsRepository settings;

    public AdminController(AllowlistService allowlist, AuditRepository audit, TransferWorker worker,
            CounterService counters, SettingsRepository settings) {
        this.settings = settings;
        this.counters = counters;
        this.allowlist = allowlist;
        this.audit = audit;
        this.worker = worker;
    }

    /** Kept outside static/, which belongs to the dashboard. */
    @GetMapping(value = "/admin", produces = MediaType.TEXT_HTML_VALUE)
    public Resource page() {
        return new ClassPathResource("pages/admin.html");
    }

    @GetMapping("/api/allowlist")
    public List<AllowlistEntry> list() {
        return allowlist.all();
    }

    @PostMapping("/api/allowlist")
    public List<AllowlistEntry> add(@Valid @RequestBody AllowlistRequest request, Principal user) {
        String by = user.getName();
        return worker.run(() -> {
            allowlist.add(request.accountId(), request.reason(), by);
            return allowlist.all();
        });
    }

    @DeleteMapping("/api/allowlist/{accountId}")
    public Map<String, String> remove(@PathVariable long accountId, Principal user) {
        String by = user.getName();
        return worker.run(() -> {
            allowlist.remove(accountId, by);
            return Map.of("status", "REMOVED");
        });
    }

    @GetMapping("/api/counters")
    public Counters counters() {
        return counters.read();
    }

    @GetMapping("/api/mode")
    public ModeSetting mode() {
        return new ModeSetting(settings.mode());
    }

    @PutMapping("/api/mode")
    public ModeSetting setMode(@Valid @RequestBody ModeSetting request, Principal user) {
        String by = user.getName();
        return worker.run(() -> {
            settings.setMode(request.mode());
            audit.add(by, "MODE", "Mode set to " + request.mode());
            return request;
        });
    }

    @GetMapping("/api/audit")
    public List<AuditEntry> audit() {
        return audit.latest();
    }
}
