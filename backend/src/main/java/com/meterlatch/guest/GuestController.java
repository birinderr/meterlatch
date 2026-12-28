package com.meterlatch.guest;

import com.meterlatch.identity.SessionCookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Instant;

@RestController
@RequestMapping("/api/v2/guest")
@GuestEnabled
public class GuestController {

    private final GuestSessionService sessions;
    private final Clock clock;

    public GuestController(GuestSessionService sessions, Clock clock) {
        this.sessions = sessions;
        this.clock = clock;
    }

    @PostMapping("/sessions")
    public ResponseEntity<GuestSessionService.GuestSession> create(HttpServletRequest http) {
        GuestSessionService.GuestSession session = sessions.create();
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, SessionCookie.issue(
                        http, session.token(), Instant.parse(session.expiresAt()), clock.instant()).toString())
                .body(session);
    }
}
