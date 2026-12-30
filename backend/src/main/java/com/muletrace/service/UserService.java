package com.muletrace.service;

import com.muletrace.entity.User;
import com.muletrace.entity.UserRole;
import com.muletrace.repository.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/** Loads users for login, and creates the two demo users at startup. */
@Service
public class UserService implements UserDetailsService, ApplicationRunner {

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final String staffPassword;
    private final String securityPassword;

    public UserService(UserRepository users, PasswordEncoder encoder,
            @Value("${muletrace.users.staff-password}") String staffPassword,
            @Value("${muletrace.users.security-password}") String securityPassword) {
        this.users = users;
        this.encoder = encoder;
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
