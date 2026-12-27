package com.meterlatch.integration;

import com.meterlatch.common.ApiErrorWriter;
import com.meterlatch.common.ErrorCodes;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import tools.jackson.databind.ObjectMapper;

/** The usage API for developers' backends. It runs before the people's chain, which covers the rest of v2. */
@Configuration
public class IntegrationSecurityConfig {

    @Bean
    @Order(0)
    SecurityFilterChain integrationSecurityFilterChain(
            HttpSecurity http,
            IntegrationKeyService keyService,
            ObjectMapper objectMapper
    ) throws Exception {
        ApiErrorWriter errors = new ApiErrorWriter(objectMapper);
        // CORS stays off on purpose: a project key must never be used from a browser.
        http.securityMatcher("/api/v2/usage/**")
                .csrf(AbstractHttpConfigurer::disable)
                .cors(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint((request, response, failure) -> errors.write(
                                request, response, HttpStatus.UNAUTHORIZED,
                                ErrorCodes.INVALID_CREDENTIAL, "The project key is missing, wrong, expired or revoked"))
                        .accessDeniedHandler((request, response, denied) -> errors.write(
                                request, response, HttpStatus.FORBIDDEN,
                                ErrorCodes.INSUFFICIENT_SCOPE, "This project key does not allow that")))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/api/v2/usage/admit")
                        .hasAuthority(IntegrationKeyFilter.CAN_ADMIT)
                        .requestMatchers(HttpMethod.GET, "/api/v2/usage/**")
                        .hasAuthority(IntegrationKeyFilter.CAN_READ)
                        .anyRequest().denyAll()
                )
                .addFilterBefore(new IntegrationKeyFilter(keyService), UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}
