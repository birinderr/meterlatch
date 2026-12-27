package com.meterlatch.guest;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v2/guest")
@GuestEnabled
public class GuestController {

    private final GuestSessionService sessions;

    public GuestController(GuestSessionService sessions) {
        this.sessions = sessions;
    }

    @PostMapping("/sessions")
    public ResponseEntity<GuestSessionService.GuestSession> create() {
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(sessions.create());
    }
}
