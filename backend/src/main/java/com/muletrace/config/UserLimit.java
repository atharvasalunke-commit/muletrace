package com.muletrace.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * The server answers 200 requests at a time. This keeps one user from taking them all. An open
 * dashboard uses about 8 at once.
 */
class UserLimit extends OncePerRequestFilter {

    static final int AT_ONCE = 50;

    private final Map<String, Integer> running = new ConcurrentHashMap<>();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String user = request.getRemoteUser();
        if (user == null) {
            chain.doFilter(request, response);
            return;
        }
        try {
            if (running.merge(user, 1, Integer::sum) > AT_ONCE) {
                response.setStatus(429);
                response.setContentType("application/json");
                response.getWriter().write("{\"error\":\"Too many requests at once\"}");
            } else {
                chain.doFilter(request, response);
            }
        } finally {
            running.computeIfPresent(user, (name, n) -> n == 1 ? null : n - 1);
        }
    }
}
