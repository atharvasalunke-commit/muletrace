package com.muletrace.service;

import com.muletrace.dto.RegisterRequest;
import com.muletrace.dto.UserResponse;
import com.muletrace.entity.User;
import com.muletrace.entity.UserRole;
import com.muletrace.repository.AuditRepository;
import com.muletrace.repository.UserRepository;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Registration and login. Also creates the two built-in users at startup. */
@Service
public class UserService implements ApplicationRunner {

    /** Has a real hash that no password matches. */
    private final User nobody;
    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final String staffPassword;
    private final String securityPassword;

    private final DashboardService dashboards;
    private final AuditRepository audit;
    private final LoginLimiter limiter;
    private final SeedService samples;
    private final SpaceService spaces;

    public UserService(UserRepository users, PasswordEncoder encoder, DashboardService dashboards,
            AuditRepository audit, LoginLimiter limiter, SeedService samples, SpaceService spaces,
            @Value("${muletrace.users.staff-password}") String staffPassword,
            @Value("${muletrace.users.security-password}") String securityPassword) {
        this.users = users;
        this.encoder = encoder;
        this.nobody = new User("", encoder.encode(UUID.randomUUID().toString()), UserRole.STAFF);
        this.dashboards = dashboards;
        this.audit = audit;
        this.limiter = limiter;
        this.samples = samples;
        this.spaces = spaces;
        this.staffPassword = staffPassword;
        this.securityPassword = securityPassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        save("staff", staffPassword, UserRole.STAFF);
        save("security", securityPassword, UserRole.SECURITY);
    }

    private void save(String username, String password, UserRole role) {
        if (password.isBlank()) {
            throw new IllegalStateException("Set STAFF_PASSWORD and SECURITY_PASSWORD (see README)");
        }
        users.save(new User(username, encoder.encode(password), role));
        dashboards.createFor(username, role);
    }

    /** Slow on purpose, so do it before going on the transfer worker, where payments would wait. */
    public String hash(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new BadRequestException("Password is too long");
        }
        return encoder.encode(password);
    }

    /** Call on the transfer worker, so two people cannot take one name at the same time. */
    @Transactional
    public UserResponse register(RegisterRequest request, String passwordHash) {
        if (users.existsById(request.username())) {
            throw new ConflictException("That username is taken");
        }
        users.save(new User(request.username(), passwordHash, request.role()));
        users.flush();
        dashboards.createFor(request.username(), request.role());
        Space own = spaces.of(request.username());
        samples.seed(own);
        audit.add(own.start(), request.username(), "REGISTER", "Registered as " + request.role());
        return new UserResponse(request.username(), request.role());
    }

    /**
     * Empty if the name or the password is wrong. MySQL ignores case and accents in names, so
     * other spellings are turned into the real one or refused: they must not get extra tries.
     */
    public Optional<UserResponse> check(String typed, String password, String address) {
        limiter.checkAddress(address);
        String username = typed.toLowerCase(Locale.ROOT);
        if (!username.matches(RegisterRequest.USERNAME)) {
            return Optional.empty();
        }
        limiter.beforeTry(username);
        Optional<UserResponse> user = users.findById(username)
                // for an unknown name too, so that the answer takes equally long
                .or(() -> Optional.of(nobody))
                .filter(u -> encoder.matches(password, u.getPasswordHash()) && u != nobody)
                .map(u -> new UserResponse(u.getUsername(), u.getRole()));
        if (user.isPresent()) {
            limiter.succeeded(username);
        } else {
            limiter.failedFrom(address);
        }
        return user;
    }
}
