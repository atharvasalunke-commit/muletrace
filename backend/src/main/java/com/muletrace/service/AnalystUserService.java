package com.muletrace.service;

import com.muletrace.entity.AnalystUser;
import com.muletrace.repository.AnalystUserRepository;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages BCrypt analyst accounts in MySQL.
 * Public self-registration only permits VIEWER or MAKER (never CHECKER or ADMIN).
 */
@Service
public class AnalystUserService {

    private static final Set<String> SELF_SIGNUP_ROLES = Set.of("VIEWER", "MAKER");

    private final AnalystUserRepository users;
    private final PasswordEncoder encoder;
    private final AuditLogService audit;

    public AnalystUserService(AnalystUserRepository users, PasswordEncoder encoder, AuditLogService audit) {
        this.users = users;
        this.encoder = encoder;
        this.audit = audit;
    }

    @Transactional
    public void ensureSeedUser(String username, String rawPassword, String roles) {
        if (!users.existsById(username)) {
            users.save(new AnalystUser(username, encoder.encode(rawPassword), roles));
        }
    }

    @Transactional
    public AnalystUser register(String rawUsername, String rawPassword, String rawRole) {
        String username = rawUsername.trim().toLowerCase(Locale.ROOT);
        if (!username.matches("[a-z0-9._-]{3,32}")) {
            throw new BadRequestException("Username must be 3-32 chars (letters, numbers, ., _, -)");
        }
        if (users.existsById(username)) {
            throw new ConflictException("Username already exists: " + username);
        }
        String role = (rawRole == null || rawRole.isBlank()) ? "VIEWER" : rawRole.trim().toUpperCase(Locale.ROOT);
        if (!SELF_SIGNUP_ROLES.contains(role)) {
            throw new BadRequestException("Self-signup supports VIEWER or MAKER only; CHECKER/ADMIN require admin provisioning");
        }
        AnalystUser saved = users.save(new AnalystUser(username, encoder.encode(rawPassword), "ROLE_" + role));
        audit.record("USER_REGISTERED", username, null, null,
                "Created new analyst account '" + username + "' with role " + role);
        return saved;
    }

    public static List<String> parseRoles(String csvRoles) {
        return Arrays.stream(csvRoles.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }
}
