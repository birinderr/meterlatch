package com.meterlatch.integration;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Identifies a developer's backend from its project key. Not a bean, so only its own chain runs it. */
class IntegrationKeyFilter extends OncePerRequestFilter {

    static final String CAN_ADMIT = "usage:admit";
    static final String CAN_READ = "usage:read";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final int MAX_KEY_LENGTH = 256;

    private final IntegrationKeyService keyService;

    IntegrationKeyFilter(IntegrationKeyService keyService) {
        this.keyService = keyService;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith(BEARER_PREFIX)) {
            String rawKey = header.substring(BEARER_PREFIX.length()).trim();
            if (!rawKey.isEmpty() && rawKey.length() <= MAX_KEY_LENGTH) {
                keyService.authenticate(rawKey).ifPresent(principal ->
                        SecurityContextHolder.getContext().setAuthentication(
                                new UsernamePasswordAuthenticationToken(principal, null, authorities(principal))));
            }
        }
        filterChain.doFilter(request, response);
    }

    private static List<GrantedAuthority> authorities(IntegrationPrincipal principal) {
        List<GrantedAuthority> authorities = new ArrayList<>();
        if (principal.canAdmit()) {
            authorities.add(new SimpleGrantedAuthority(CAN_ADMIT));
        }
        if (principal.canRead()) {
            authorities.add(new SimpleGrantedAuthority(CAN_READ));
        }
        return List.copyOf(authorities);
    }
}
