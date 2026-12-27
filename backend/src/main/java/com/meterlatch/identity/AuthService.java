package com.meterlatch.identity;

import com.meterlatch.admission.auth.ApiKeyHasher;
import com.meterlatch.common.ApiException;
import com.meterlatch.common.ErrorCodes;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
public class AuthService {

    private static final String TOKEN_PREFIX = "mls_";
    private static final int TOKEN_BYTES = 32;
    private static final int MIN_PASSWORD_LENGTH = 10;
    /** BCrypt ignores everything after 72 bytes, so longer passwords are refused, not cut. */
    private static final int MAX_PASSWORD_BYTES = 72;

    private final AccountProperties properties;
    private final UserRepository userRepository;
    private final SessionRepository sessionRepository;
    private final AccountThrottle throttle;
    private final PasswordEncoder passwordEncoder;
    private final ApiKeyHasher hasher;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final String unknownUserHash;

    public AuthService(
            AccountProperties properties,
            UserRepository userRepository,
            SessionRepository sessionRepository,
            AccountThrottle throttle,
            PasswordEncoder passwordEncoder,
            ApiKeyHasher hasher,
            Clock clock
    ) {
        this.properties = properties;
        this.userRepository = userRepository;
        this.sessionRepository = sessionRepository;
        this.throttle = throttle;
        this.passwordEncoder = passwordEncoder;
        this.hasher = hasher;
        this.clock = clock;
        this.unknownUserHash = passwordEncoder.encode(newToken());
    }

    public boolean registrationEnabled() {
        return properties.registrationEnabled();
    }

    @Transactional
    public SignedIn register(String email, String password) {
        if (!properties.registrationEnabled()) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    ErrorCodes.REGISTRATION_CLOSED,
                    "New accounts are not open on this server"
            );
        }
        requireUsablePassword(password);
        throttle.takeRegistration();
        String normalized = normalize(email);
        UUID userId = UUID.randomUUID();
        if (!userRepository.insert(userId, normalized, passwordEncoder.encode(password), clock.instant())) {
            throw ApiException.conflict(ErrorCodes.ALREADY_EXISTS, "An account with this email already exists");
        }
        return openSession(userId, normalized);
    }

    @Transactional
    public SignedIn login(String email, String password) {
        String normalized = normalize(email);
        throttle.takeLogin(normalized);
        Optional<UserRepository.StoredUser> user = userRepository.findByEmail(normalized);
        // Always check a hash, so response time does not reveal whether the account exists.
        String storedHash = user.map(UserRepository.StoredUser::passwordHash).orElse(unknownUserHash);
        boolean matches = passwordBytes(password) <= MAX_PASSWORD_BYTES
                && passwordEncoder.matches(password, storedHash);
        if (user.isEmpty() || !matches || !user.get().active()) {
            throw new ApiException(
                    HttpStatus.UNAUTHORIZED,
                    ErrorCodes.INVALID_CREDENTIAL,
                    "Email or password is incorrect"
            );
        }
        sessionRepository.deleteFinished(user.get().id(), clock.instant());
        return openSession(user.get().id(), normalized);
    }

    public void logout(OperatorPrincipal operator) {
        sessionRepository.revoke(operator.sessionId(), clock.instant());
    }

    public Optional<OperatorPrincipal> authenticate(String rawToken) {
        if (!rawToken.startsWith(TOKEN_PREFIX)) {
            return Optional.empty();
        }
        return sessionRepository.findActive(hasher.hash(rawToken), clock.instant());
    }

    private SignedIn openSession(UUID userId, String email) {
        String token = newToken();
        Instant now = clock.instant();
        Instant expiresAt = now.plus(Duration.ofMinutes(properties.sessionTtlMinutes()));
        sessionRepository.insert(UUID.randomUUID(), userId, hasher.hash(token), now, expiresAt);
        return new SignedIn(token, email, expiresAt);
    }

    private String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return TOKEN_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static void requireUsablePassword(String password) {
        if (password.length() < MIN_PASSWORD_LENGTH || passwordBytes(password) > MAX_PASSWORD_BYTES) {
            throw ApiException.invalid("Password must be " + MIN_PASSWORD_LENGTH + " to 72 characters");
        }
    }

    private static int passwordBytes(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length;
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    /** The raw token is returned once and never stored. */
    public record SignedIn(String token, String email, Instant expiresAt) {
    }
}
