package com.muletrace.controller;

import com.muletrace.config.SecurityConfig;
import com.muletrace.dto.LoginRequest;
import com.muletrace.dto.LoginResponse;
import com.muletrace.dto.RegisterRequest;
import com.muletrace.dto.UserResponse;
import com.muletrace.service.LoggedOutTokens;
import com.muletrace.service.LoginLimiter;
import com.muletrace.service.TokenService;
import com.muletrace.service.TransferWorker;
import com.muletrace.service.UserService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.WebUtils;

@RestController
public class AuthController {

    private final UserService users;
    private final TokenService tokens;
    private final TransferWorker worker;
    private final LoginLimiter limiter;
    private final LoggedOutTokens loggedOut;
    private final JwtDecoder decoder;

    public AuthController(UserService users, TokenService tokens, TransferWorker worker,
            LoginLimiter limiter, LoggedOutTokens loggedOut, JwtDecoder decoder) {
        this.limiter = limiter;
        this.loggedOut = loggedOut;
        this.decoder = decoder;
        this.users = users;
        this.tokens = tokens;
        this.worker = worker;
    }

    @GetMapping(value = "/login", produces = MediaType.TEXT_HTML_VALUE)
    public Resource loginPage() {
        return new ClassPathResource("pages/login.html");
    }

    @GetMapping(value = "/register", produces = MediaType.TEXT_HTML_VALUE)
    public Resource registerPage() {
        return new ClassPathResource("pages/register.html");
    }

    @PostMapping("/api/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse register(@Valid @RequestBody RegisterRequest request, HttpServletRequest http) {
        limiter.beforeRegister(http.getRemoteAddr());
        String hash = users.hash(request.password());
        return worker.run(() -> users.register(request, hash));
    }

    @PostMapping("/api/auth/login")
    public ResponseEntity<Object> login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        var user = users.check(request.username(), request.password(), http.getRemoteAddr());
        if (user.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Wrong username or password"));
        }
        String token = tokens.issue(user.get());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie(token, TokenService.LIFETIME, http))
                .body(new LoginResponse(token, user.get().username(), user.get().role()));
    }

    /** Forgets the token in this browser, and stops any copy of it from working. */
    @GetMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest http) {
        Cookie cookie = WebUtils.getCookie(http, SecurityConfig.TOKEN_COOKIE);
        if (cookie != null) {
            try {
                Jwt token = decoder.decode(cookie.getValue());
                loggedOut.add(token.getId(), token.getExpiresAt());
            } catch (JwtException e) {
                // already expired or not ours: nothing to stop
            }
        }
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create("/login"))
                .header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO, http))
                .build();
    }

    private static String cookie(String value, Duration age, HttpServletRequest request) {
        return ResponseCookie.from(SecurityConfig.TOKEN_COOKIE, value)
                .httpOnly(true)
                .secure(request.isSecure())
                .sameSite("Strict")
                .path("/")
                .maxAge(age)
                .build()
                .toString();
    }
}
