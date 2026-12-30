package com.muletrace.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

/** Everyone must log in. Only a SECURITY user may release a hold. */
@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain security(HttpSecurity http) throws Exception {
        return http
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(HttpMethod.POST, "/api/cases/*/release", "/api/allowlist").hasRole("SECURITY")
                        .requestMatchers(HttpMethod.DELETE, "/api/allowlist/*").hasRole("SECURITY")
                        .anyRequest().authenticated())
                // Spring's built-in login page for browsers, basic auth for scripts
                .formLogin(form -> form.defaultSuccessUrl("/", true).permitAll())
                .httpBasic(Customizer.withDefaults())
                // the session cookie is SameSite=Strict, so no CSRF token is needed
                .csrf(AbstractHttpConfigurer::disable)
                .exceptionHandling(errors -> errors
                        // the API answers 401 instead of redirecting to the login page
                        .defaultAuthenticationEntryPointFor(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
                                request -> request.getRequestURI().startsWith("/api/"))
                        .accessDeniedHandler((request, response, denied) -> forbidden(request, response)))
                .build();
    }

    private static void forbidden(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setStatus(HttpStatus.FORBIDDEN.value());
        response.setContentType("application/json");
        String action = request.getRequestURI().endsWith("/release") ? "release a hold" : "change this";
        response.getWriter().write("{\"error\":\"Only a security officer can " + action + "\"}");
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
