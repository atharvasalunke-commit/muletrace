package com.muletrace.service;

import com.muletrace.dto.UserResponse;
import java.util.List;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.web.authentication.WebAuthenticationDetails;
import org.springframework.stereotype.Component;

/** Basic auth uses the same check as the login page, so the limit cannot be skipped that way. */
@Component
public class PasswordLogin implements AuthenticationProvider {

    private final UserService users;

    public PasswordLogin(UserService users) {
        this.users = users;
    }

    @Override
    public Authentication authenticate(Authentication login) {
        String address = login.getDetails() instanceof WebAuthenticationDetails d ? d.getRemoteAddress() : "unknown";
        try {
            UserResponse user = users.check(login.getName(), String.valueOf(login.getCredentials()), address)
                    .orElseThrow(() -> new BadCredentialsException("Wrong username or password"));
            return UsernamePasswordAuthenticationToken.authenticated(user.username(), null,
                    List.of(new SimpleGrantedAuthority("ROLE_" + user.role())));
        } catch (TooManyTriesException e) {
            throw new LockedException(e.getMessage());
        }
    }

    @Override
    public boolean supports(Class<?> type) {
        return UsernamePasswordAuthenticationToken.class.isAssignableFrom(type);
    }
}
