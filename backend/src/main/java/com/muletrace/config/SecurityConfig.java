package com.muletrace.config;

import com.muletrace.entity.AnalystUser;
import com.muletrace.repository.AnalystUserRepository;
import com.muletrace.service.AnalystUserService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Stateless RBAC configuration backed by MySQL `analyst_users` (BCrypt hashes).
 * Demo accounts are seeded on startup from application.properties / env vars.
 */
@Configuration
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public UserDetailsService userDetailsService(AnalystUserRepository users) {
        return username -> {
            AnalystUser u = users.findById(username)
                    .orElseThrow(() -> new UsernameNotFoundException("Unknown analyst: " + username));
            var authorities = AnalystUserService.parseRoles(u.getRoles()).stream()
                    .map(SimpleGrantedAuthority::new)
                    .toList();
            return new User(u.getUsername(), u.getPasswordHash(), authorities);
        };
    }

    @Bean
    public ApplicationRunner seedDemoAnalysts(
            AnalystUserService analystUsers,
            @Value("${muletrace.auth.viewer-password}") String viewerPassword,
            @Value("${muletrace.auth.maker-password}") String makerPassword,
            @Value("${muletrace.auth.checker-password}") String checkerPassword,
            @Value("${muletrace.auth.admin-password}") String adminPassword) {
        return args -> {
            analystUsers.ensureSeedUser("viewer", viewerPassword, "ROLE_VIEWER");
            analystUsers.ensureSeedUser("maker", makerPassword, "ROLE_MAKER");
            analystUsers.ensureSeedUser("checker", checkerPassword, "ROLE_CHECKER");
            analystUsers.ensureSeedUser("admin", adminPassword, "ROLE_ADMIN,ROLE_MAKER,ROLE_CHECKER");
        };
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(Customizer.withDefaults())
                .authorizeHttpRequests(auth -> auth
                        // Static dashboard shell loads so users can sign in or register
                        .requestMatchers(HttpMethod.GET, "/", "/index.html", "/bank.html", "/styles.css", "/app.js", "/favicon.ico")
                        .permitAll()
                        // Self-signup endpoint (restricted to VIEWER / MAKER roles only)
                        .requestMatchers(HttpMethod.POST, "/api/auth/register").permitAll()
                        // Auth check & read endpoints require any authenticated role
                        .requestMatchers(HttpMethod.GET, "/api/**").authenticated()
                        // Simulator & transfer actions
                        .requestMatchers(HttpMethod.POST, "/api/transfers", "/api/simulator/**")
                        .hasAnyRole("MAKER", "CHECKER", "ADMIN")
                        // Maker-Checker workflow
                        .requestMatchers(HttpMethod.POST, "/api/cases/*/release-requests")
                        .hasAnyRole("MAKER", "ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/cases/*/release-requests/*/approve",
                                "/api/cases/*/release-requests/*/reject")
                        .hasAnyRole("CHECKER", "ADMIN")
                        // Direct release kept for senior officers / admin & backward compatibility
                        .requestMatchers(HttpMethod.POST, "/api/cases/*/release")
                        .hasAnyRole("CHECKER", "ADMIN")
                        // Co-pilot hold approval
                        .requestMatchers(HttpMethod.POST, "/api/cases/*/approve-hold")
                        .hasAnyRole("MAKER", "CHECKER", "ADMIN")
                        // Allowlist & LLM CSV import
                        .requestMatchers(HttpMethod.POST, "/api/allowlist", "/api/import/parse").hasAnyRole("MAKER", "CHECKER", "ADMIN")
                        .requestMatchers(HttpMethod.DELETE, "/api/allowlist/*").hasAnyRole("MAKER", "CHECKER", "ADMIN")
                        // Rollout mode & DB admin actions require CHECKER or ADMIN
                        .requestMatchers(HttpMethod.PUT, "/api/settings/rollout-mode")
                        .hasAnyRole("CHECKER", "ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/db/test-connection", "/api/db/verify-immutability")
                        .hasAnyRole("CHECKER", "ADMIN")
                        .anyRequest().authenticated())
                .build();
    }

    public static String currentActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getName())) {
            return "system";
        }
        return auth.getName();
    }
}
