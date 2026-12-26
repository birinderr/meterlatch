package com.meterlatch;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class MeterLatchApplication {

    public static void main(String[] args) {
        SpringApplication.run(MeterLatchApplication.class, args);
    }
}
