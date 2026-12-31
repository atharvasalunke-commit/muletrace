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
import com.muletrace.service.Space;
import com.muletrace.service.SpaceService;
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
    private final SpaceService spaces;

    public AdminController(AllowlistService allowlist, AuditRepository audit, TransferWorker worker,
            CounterService counters, SettingsRepository settings,
            SpaceService spaces) {
        this.spaces = spaces;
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
    public List<AllowlistEntry> list(Principal user) {
        return allowlist.all(spaces.of(user));
    }

    @PostMapping("/api/allowlist")
    public List<AllowlistEntry> add(@Valid @RequestBody AllowlistRequest request, Principal user) {
        String by = user.getName();
        Space space = spaces.of(user);
        return worker.run(() -> {
            allowlist.add(space, request.accountId(), request.reason(), by);
            return allowlist.all(space);
        });
    }

    @DeleteMapping("/api/allowlist/{accountId}")
    public Map<String, String> remove(@PathVariable long accountId, Principal user) {
        String by = user.getName();
        return worker.run(() -> {
            allowlist.remove(spaces.of(user), accountId, by);
            return Map.of("status", "REMOVED");
        });
    }

    @GetMapping("/api/counters")
    public Counters counters(Principal user) {
        return counters.read(spaces.of(user));
    }

    @GetMapping("/api/mode")
    public ModeSetting mode(Principal user) {
        return new ModeSetting(settings.mode(spaces.of(user).start()));
    }

    @PutMapping("/api/mode")
    public ModeSetting setMode(@Valid @RequestBody ModeSetting request, Principal user) {
        String by = user.getName();
        return worker.run(() -> {
            long space = spaces.of(user).start();
            settings.setMode(space, request.mode());
            audit.add(space, by, "MODE", "Mode set to " + request.mode());
            return request;
        });
    }

    @GetMapping("/api/audit")
    public List<AuditEntry> audit(Principal user) {
        return audit.latest(spaces.of(user).start());
    }
}
