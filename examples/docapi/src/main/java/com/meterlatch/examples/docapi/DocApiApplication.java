package com.meterlatch.examples.docapi;

import com.meterlatch.client.MeterLatchClient;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
@ConfigurationPropertiesScan
public class DocApiApplication {

    public static void main(String[] args) {
        SpringApplication.run(DocApiApplication.class, args);
    }

    @Bean
    UsageGate usageGate(DocApiProperties properties) {
        MeterLatchClient client =
                MeterLatchClient.builder(properties.meterlatchUrl(), properties.meterlatchKey()).build();
        return client::admit;
    }
}
