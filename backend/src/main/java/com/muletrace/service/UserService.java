package com.muletrace.service;

import com.muletrace.dto.RegisterRequest;
import com.muletrace.dto.UserResponse;
import com.muletrace.entity.User;
import com.muletrace.entity.UserRole;
import com.muletrace.repository.AuditRepository;
import com.muletrace.repository.UserRepository;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Registration and login. Also creates the two built-in users at startup. */
@Service
public class UserService implements UserDetailsService, ApplicationRunner {

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final String staffPassword;
    private final String securityPassword;

    private final DashboardService dashboards;
    private final AuditRepository audit;

    public UserService(UserRepository users, PasswordEncoder encoder, DashboardService dashboards,
            AuditRepository audit,
            @Value("${muletrace.users.staff-password}") String staffPassword,
            @Value("${muletrace.users.security-password}") String securityPassword) {
        this.users = users;
        this.encoder = encoder;
        this.dashboards = dashboards;
        this.audit = audit;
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

    /** Call on the transfer worker, so two people cannot take one name at the same time. */
    @Transactional
    public UserResponse register(RegisterRequest request) {
        if (request.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new BadRequestException("Password is too long");
        }
        if (users.existsById(request.username())) {
            throw new ConflictException("That username is taken");
        }
        users.save(new User(request.username(), encoder.encode(request.password()), request.role()));
        users.flush();
        dashboards.createFor(request.username(), request.role());
        audit.add(request.username(), "REGISTER", "Registered as " + request.role());
        return new UserResponse(request.username(), request.role());
    }

    /** Empty if the name or the password is wrong. */
    public Optional<UserResponse> check(String username, String password) {
        return users.findById(username)
                .filter(u -> encoder.matches(password, u.getPasswordHash()))
                .map(u -> new UserResponse(u.getUsername(), u.getRole()));
    }

    @Override
    public UserDetails loadUserByUsername(String username) {
        User user = users.findById(username)
                .orElseThrow(() -> new UsernameNotFoundException("Unknown user"));
        return org.springframework.security.core.userdetails.User.withUsername(user.getUsername())
                .password(user.getPasswordHash())
                .roles(user.getRole().name())
                .build();
    }
}
