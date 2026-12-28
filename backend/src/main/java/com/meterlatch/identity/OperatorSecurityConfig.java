package com.meterlatch.identity;

import com.meterlatch.common.ApiErrorWriter;
import com.meterlatch.common.ErrorCodes;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.session.NullAuthenticatedSessionStrategy;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import tools.jackson.databind.ObjectMapper;

/** The control API for people. It is separate from the API-key chain, so neither credential works on the other. */
@Configuration
@EnableConfigurationProperties(AccountProperties.class)
public class OperatorSecurityConfig {

    @Bean
    @Order(1)
    SecurityFilterChain operatorSecurityFilterChain(
            HttpSecurity http,
            AuthService authService,
            ObjectMapper objectMapper
    ) throws Exception {
        ApiErrorWriter writer = new ApiErrorWriter(objectMapper);
        CookieCsrfTokenRepository csrfCookies = CookieCsrfTokenRepository.withHttpOnlyFalse();
        csrfCookies.setCookiePath("/");
        // Browser sessions ride in a cookie, so a change must also prove it came from this site.
        // A Bearer token is not sent automatically, so those callers skip the CSRF check.
        // Each request signs in again from that cookie. Spring would treat that as a fresh
        // login and delete the CSRF cookie, so the next change from the browser would fail.
        http.securityMatcher("/api/v2/**")
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfCookies)
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
                        .requireCsrfProtectionMatcher(OperatorSecurityConfig::needsCsrf)
                        .sessionAuthenticationStrategy(new NullAuthenticatedSessionStrategy()))
                .cors(Customizer.withDefaults())
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, failure) -> writer.write(
                                request, response, HttpStatus.UNAUTHORIZED,
                                ErrorCodes.UNAUTHORIZED, "Sign in to continue"))
                        .accessDeniedHandler((request, response, denied) -> writer.write(
                                request, response, HttpStatus.FORBIDDEN,
                                ErrorCodes.FORBIDDEN, "This account cannot perform that action")))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/api/v2/auth/config").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v2/auth/register", "/api/v2/auth/login").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v2/guest/sessions").permitAll()
                        .anyRequest().hasRole("OPERATOR")
                )
                .addFilterBefore(new OperatorSessionFilter(authService), UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(new CsrfCookieFilter(), CsrfFilter.class);
        return http.build();
    }

    private static boolean needsCsrf(HttpServletRequest request) {
        String method = request.getMethod();
        if ("GET".equals(method) || "HEAD".equals(method) || "TRACE".equals(method) || "OPTIONS".equals(method)) {
            return false;
        }
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        return authorization == null || !authorization.startsWith("Bearer ");
    }
}
