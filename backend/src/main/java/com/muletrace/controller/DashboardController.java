package com.muletrace.controller;

import com.muletrace.dto.DashboardRequest;
import com.muletrace.dto.DashboardResponse;
import com.muletrace.service.DashboardService;
import jakarta.validation.Valid;
import java.security.Principal;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Each user's own dashboard. The user is always the one logged in, never a request field. */
@RestController
public class DashboardController {

    private final DashboardService dashboards;

    public DashboardController(DashboardService dashboards) {
        this.dashboards = dashboards;
    }

    @GetMapping(value = "/me", produces = MediaType.TEXT_HTML_VALUE)
    public Resource page() {
        return new ClassPathResource("pages/me.html");
    }

    @GetMapping("/api/me/dashboard")
    public DashboardResponse mine(Principal user) {
        return dashboards.get(user.getName());
    }

    @PutMapping("/api/me/dashboard")
    public DashboardResponse change(@Valid @RequestBody DashboardRequest request, Principal user) {
        return dashboards.update(user.getName(), request);
    }
}
