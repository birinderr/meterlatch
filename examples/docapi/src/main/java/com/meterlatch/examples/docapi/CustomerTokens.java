package com.meterlatch.examples.docapi;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Optional;

/** Stands in for a real sign-in. The customer always comes from the token, never from the request body. */
@Component
public class CustomerTokens {

    private static final String BEARER = "Bearer ";

    private final List<Entry> entries;

    public CustomerTokens(DocApiProperties properties) {
        this.entries = properties.customers().stream().map(CustomerTokens::parse).toList();
    }

    public Optional<String> customerFor(String authorization) {
        if (authorization == null || !authorization.startsWith(BEARER)) {
            return Optional.empty();
        }
        byte[] token = authorization.substring(BEARER.length()).trim().getBytes(StandardCharsets.UTF_8);
        return entries.stream()
                .filter(entry -> MessageDigest.isEqual(entry.token(), token))
                .map(Entry::customerId)
                .findFirst();
    }

    private static Entry parse(String pair) {
        String[] parts = pair.trim().split("=", 2);
        if (parts.length != 2 || parts[0].length() < 16 || parts[1].isBlank()) {
            throw new IllegalArgumentException("Each customer must be token=customerId, with a token of 16 characters or more");
        }
        return new Entry(parts[0].getBytes(StandardCharsets.UTF_8), parts[1]);
    }

    private record Entry(byte[] token, String customerId) {
    }
}
