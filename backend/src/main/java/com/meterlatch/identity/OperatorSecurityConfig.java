package com.meterlatch.identity;

import com.meterlatch.common.ApiErrorWriter;
import com.meterlatch.common.ErrorCodes;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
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
        // CSRF protection is not needed: the token is sent in a header, never in a cookie.
        http.securityMatcher("/api/v2/**")
                .csrf(AbstractHttpConfigurer::disable)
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
                .addFilterBefore(new OperatorSessionFilter(authService), UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}
