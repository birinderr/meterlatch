package com.meterlatch.admission.auth;

import com.meterlatch.common.ApiError;
import com.meterlatch.common.ErrorCodes;
import com.meterlatch.common.RequestIdFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.Clock;
import java.util.Optional;

@Component
public class ApiKeyAuthenticationFilter extends OncePerRequestFilter {

    static final String DEMO_SESSIONS_PATH = "/api/v1/demo/sessions";
    private static final String BEARER_PREFIX = "Bearer ";

    private final ApiKeyHasher hasher;
    private final TenantRepository tenantRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public ApiKeyAuthenticationFilter(
            ApiKeyHasher hasher,
            TenantRepository tenantRepository,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.hasher = hasher;
        this.tenantRepository = tenantRepository;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.startsWith("/actuator/health")
                || ("POST".equals(request.getMethod()) && DEMO_SESSIONS_PATH.equals(path));
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.startsWith(BEARER_PREFIX) || header.length() <= BEARER_PREFIX.length()) {
            writeUnauthorized(request, response, "Missing or invalid Authorization header");
            return;
        }

        String rawKey = header.substring(BEARER_PREFIX.length()).trim();
        if (rawKey.isEmpty() || rawKey.length() > 256) {
            writeUnauthorized(request, response, "Invalid credential");
            return;
        }

        Optional<TenantPrincipal> tenant = tenantRepository.findByApiKeyHash(hasher.hash(rawKey));
        if (tenant.isEmpty() || !tenant.get().active() || tenant.get().expired(clock.instant())) {
            writeUnauthorized(request, response, "Invalid credential");
            return;
        }

        UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                tenant.get(),
                null,
                AuthorityUtils.createAuthorityList(tenant.get().demo() ? "ROLE_DEMO" : "ROLE_TENANT")
        );
        SecurityContextHolder.getContext().setAuthentication(authentication);
        filterChain.doFilter(request, response);
    }

    private void writeUnauthorized(
            HttpServletRequest request,
            HttpServletResponse response,
            String message
    ) throws IOException {
        Object requestId = request.getAttribute(RequestIdFilter.ATTR);
        ApiError error = new ApiError(
                ErrorCodes.UNAUTHORIZED,
                message,
                requestId == null ? "unknown" : requestId.toString(),
                null,
                null
        );
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), error);
    }
}
