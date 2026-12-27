package com.meterlatch.identity;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v2/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @GetMapping("/config")
    public AuthConfig config() {
        return new AuthConfig(authService.registrationEnabled());
    }

    @PostMapping("/register")
    public ResponseEntity<AuthService.SignedIn> register(@Valid @RequestBody Credentials request) {
        return noStore(HttpStatus.CREATED, authService.register(request.email(), request.password()));
    }

    @PostMapping("/login")
    public ResponseEntity<AuthService.SignedIn> login(@Valid @RequestBody Credentials request) {
        return noStore(HttpStatus.OK, authService.login(request.email(), request.password()));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@AuthenticationPrincipal OperatorPrincipal operator) {
        authService.logout(operator);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    public Me me(@AuthenticationPrincipal OperatorPrincipal operator) {
        return new Me(operator.userId().toString(), operator.email());
    }

    private static ResponseEntity<AuthService.SignedIn> noStore(HttpStatus status, AuthService.SignedIn body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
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

    public record Me(String userId, String email) {
    }
}
