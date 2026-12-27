package com.meterlatch.guest;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Configuration
@GuestEnabled
@EnableConfigurationProperties(GuestProperties.class)
public class GuestConfig {

    /** Shared by every guest, so visitors cannot take every database connection. */
    @Bean(destroyMethod = "shutdownNow")
    ExecutorService guestBurstExecutor(GuestProperties properties) {
        return Executors.newFixedThreadPool(
                properties.burstThreads(),
                Thread.ofPlatform().name("guest-burst-", 0).daemon().factory()
        );
    }
}
