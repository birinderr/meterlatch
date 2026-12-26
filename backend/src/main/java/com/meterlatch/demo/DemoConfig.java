package com.meterlatch.demo;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Configuration
@DemoEnabled
@EnableConfigurationProperties(DemoProperties.class)
public class DemoConfig {

    /** Shared by all runs, so visitors cannot take every database connection. */
    @Bean(destroyMethod = "shutdownNow")
    ExecutorService demoBurstExecutor(DemoProperties properties) {
        return Executors.newFixedThreadPool(
                properties.burstThreads(),
                Thread.ofPlatform().name("demo-burst-", 0).daemon().factory()
        );
    }
}
