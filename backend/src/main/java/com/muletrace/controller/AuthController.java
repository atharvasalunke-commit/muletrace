package com.muletrace.controller;

import com.muletrace.dto.RegisterRequest;
import com.muletrace.entity.AnalystUser;
import com.muletrace.service.AnalystUserService;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AnalystUserService analystUsers;

    public AuthController(AnalystUserService analystUsers) {
        this.analystUsers = analystUsers;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> register(@Valid @RequestBody RegisterRequest request) {
        AnalystUser user = analystUsers.register(request.username(), request.password(), request.role());
        return Map.of(
                "username", user.getUsername(),
                "roles", AnalystUserService.parseRoles(user.getRoles()));
    }
}
