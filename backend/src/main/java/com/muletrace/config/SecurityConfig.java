package com.muletrace.config;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.header.HeaderWriterFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;

/**
 * Everyone logs in. A browser holds the JWT in a cookie, other clients send it as a Bearer
 * header; scripts may use basic auth. Releases and settings need the SECURITY role.
 */
@Configuration
public class SecurityConfig {

    public static final String TOKEN_COOKIE = "mt_token";

    private static final Set<String> OPEN = Set.of(
            "/login", "/register", "/logout", "/api/auth/login", "/api/auth/register", "/assets/login-hero.mp4");

    @Bean
    SecurityFilterChain security(HttpSecurity http) throws Exception {
        AuthenticationEntryPoint unauthorized = (request, response, error) -> unauthorized(request, response);
        AccessDeniedHandler denied = (request, response, error) -> forbidden(request, response);

        JwtAuthenticationConverter roles = new JwtAuthenticationConverter();
        roles.setJwtGrantedAuthoritiesConverter(
                jwt -> List.of(new SimpleGrantedAuthority("ROLE_" + jwt.getClaimAsString("role"))));

        String pagePolicy = PagePolicy.build();
        return http
                .addFilterBefore(new RequestGuard(), HeaderWriterFilter.class)
                .addFilterAfter(new UserLimit(), AuthorizationFilter.class)
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(pagePolicy))
                        .referrerPolicy(r -> r.policy(ReferrerPolicy.SAME_ORIGIN))
                        .permissionsPolicyHeader(p -> p.policy("camera=(), microphone=(), geolocation=()")))
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(OPEN.toArray(String[]::new)).permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/cases/*/release", "/api/cases/*/dismiss",
                                "/api/allowlist").hasRole("SECURITY")
                        .requestMatchers("/admin").hasRole("SECURITY")
                        .requestMatchers(HttpMethod.PUT, "/api/mode").hasRole("SECURITY")
                        .requestMatchers(HttpMethod.DELETE, "/api/allowlist/*").hasRole("SECURITY")
                        .anyRequest().authenticated())
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // RequestGuard refuses changes from other websites, and the cookie is SameSite=Strict
                .csrf(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .httpBasic(basic -> basic.authenticationEntryPoint(unauthorized))
                .oauth2ResourceServer(tokens -> tokens
                        .bearerTokenResolver(tokenResolver())
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(roles))
                        .authenticationEntryPoint(unauthorized)
                        .accessDeniedHandler(denied))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(unauthorized)
                        .accessDeniedHandler(denied))
                .build();
    }

    private static BearerTokenResolver tokenResolver() {
        return request -> {
            // an old token must not get in the way of logging in again
            if (OPEN.contains(request.getRequestURI())) {
                return null;
            }
            String header = request.getHeader(HttpHeaders.AUTHORIZATION);
            if (header != null) {
                return header.startsWith("Bearer ") ? header.substring(7) : null;
            }
            if (request.getCookies() != null) {
                for (Cookie cookie : request.getCookies()) {
                    if (TOKEN_COOKIE.equals(cookie.getName()) && !cookie.getValue().isEmpty()) {
                        return cookie.getValue();
                    }
                }
            }
            return null;
        };
    }

    /** The API answers 401; a browser asking for a page is sent to the login page. */
    private static void unauthorized(HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (request.getRequestURI().startsWith("/api/")) {
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
        } else {
            response.sendRedirect("/login");
        }
    }

    private static void forbidden(HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (request.getRequestURI().equals("/admin")) {
            response.sendRedirect("/me");
            return;
        }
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
