package com.meterlatch.identity;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseCookie;

import java.time.Duration;
import java.time.Instant;

/** The browser session. Script cannot read it, and a reload still sends it. */
public final class SessionCookie {

    public static final String NAME = "ml_session";
    private static final int MAX_TOKEN_LENGTH = 256;

    private SessionCookie() {
    }

    public static String read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (NAME.equals(cookie.getName())) {
                String value = cookie.getValue();
                if (value != null && !value.isBlank() && value.length() <= MAX_TOKEN_LENGTH) {
                    return value;
                }
            }
        }
        return null;
    }

    public static ResponseCookie issue(HttpServletRequest request, String token, Instant expiresAt, Instant now) {
        Duration age = Duration.between(now, expiresAt);
        if (age.isNegative() || age.isZero()) {
            return clear(request);
        }
        return base(request, token).maxAge(age).build();
    }

    public static ResponseCookie clear(HttpServletRequest request) {
        return base(request, "").maxAge(Duration.ZERO).build();
    }

    private static ResponseCookie.ResponseCookieBuilder base(HttpServletRequest request, String value) {
        return ResponseCookie.from(NAME, value)
                .httpOnly(true)
                .secure(request.isSecure())
                .sameSite("Lax")
                .path("/");
    }
}
