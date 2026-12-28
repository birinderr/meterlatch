package com.meterlatch.identity;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;

@RestController
@RequestMapping("/api/v2/auth")
public class AuthController {

    private final AuthService authService;
    private final Clock clock;

    public AuthController(AuthService authService, Clock clock) {
        this.authService = authService;
        this.clock = clock;
    }

    @GetMapping("/config")
    public AuthConfig config() {
        return new AuthConfig(authService.registrationEnabled());
    }

    @PostMapping("/register")
    public ResponseEntity<AuthService.SignedIn> register(
            @Valid @RequestBody Credentials request,
            HttpServletRequest http
    ) {
        return signedIn(HttpStatus.CREATED, authService.register(request.email(), request.password()), http);
    }

    @PostMapping("/login")
    public ResponseEntity<AuthService.SignedIn> login(
            @Valid @RequestBody Credentials request,
            HttpServletRequest http
    ) {
        return signedIn(HttpStatus.OK, authService.login(request.email(), request.password()), http);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @AuthenticationPrincipal OperatorPrincipal operator,
            HttpServletRequest http
    ) {
        authService.logout(operator);
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, SessionCookie.clear(http).toString())
                .build();
    }

    @GetMapping("/me")
    public Me me(@AuthenticationPrincipal OperatorPrincipal operator) {
        return new Me(operator.userId().toString(), operator.email(), guest(operator.email()));
    }

    private ResponseEntity<AuthService.SignedIn> signedIn(
            HttpStatus status,
            AuthService.SignedIn session,
            HttpServletRequest http
    ) {
        return ResponseEntity.status(status)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, SessionCookie.issue(
                        http, session.token(), session.expiresAt(), clock.instant()).toString())
                .body(session);
    }

    static boolean guest(String email) {
        return email.endsWith("@guest.invalid");
    }

    public record Credentials(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(max = 200) String password
    ) {
        /** Keeps the password out of logs and error messages. */
        @Override
        public String toString() {
            return "Credentials[email=" + email + "]";
        }
    }

    public record AuthConfig(boolean registrationEnabled) {
    }

    public record Me(String userId, String email, boolean guest) {
    }
}
