package com.garden.thermal.config;

import java.io.IOException;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.garden.thermal.user.AuthUser;
import com.garden.thermal.user.UserRepository;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Authenticates unattended devices (sensors / ESP32 firmware) via an
 * "X-Api-Key" header. A valid key maps to its owning user and is placed in the
 * SecurityContext, so ingestion handlers can enforce that a device only writes
 * readings for zones owned by that user.
 */
@Component
public class ApiKeyAuthFilter extends OncePerRequestFilter {

    private final UserRepository users;

    public ApiKeyAuthFilter(UserRepository users) {
        this.users = users;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        String apiKey = request.getHeader("X-Api-Key");
        if (apiKey != null && !apiKey.isBlank()
                && SecurityContextHolder.getContext().getAuthentication() == null) {
            users.findByApiKey(apiKey).ifPresent(u -> {
                AuthUser principal = new AuthUser(u.getId(), u.getUsername(), u.getPasswordHash());
                var auth = new UsernamePasswordAuthenticationToken(
                    principal, null, principal.getAuthorities());
                auth.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                SecurityContextHolder.getContext().setAuthentication(auth);
            });
        }
        filterChain.doFilter(request, response);
    }
}
