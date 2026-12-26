package com.meterlatch.metering;

import com.meterlatch.common.MeterLatchProperties;
import com.meterlatch.outbox.UsageAcceptedEvent;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;

@Component
public class UsageEventValidator {

    private final ObjectMapper objectMapper;
    private final MeterLatchProperties properties;

    public UsageEventValidator(ObjectMapper objectMapper, MeterLatchProperties properties) {
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    public UsageAcceptedEvent parse(String payload) {
        if (payload == null || payload.isBlank()) {
            throw new InvalidUsageEventException("Event payload is empty");
        }
        UsageAcceptedEvent event;
        try {
            event = objectMapper.readValue(payload, UsageAcceptedEvent.class);
        } catch (JacksonException ex) {
            throw new InvalidUsageEventException("Event payload is not valid JSON", ex);
        }
        validate(event);
        return event;
    }

    public void validate(UsageAcceptedEvent event) {
        if (event == null) {
            throw new InvalidUsageEventException("Event payload is empty");
        }
        if (event.schemaVersion() != UsageAcceptedEvent.SCHEMA_VERSION) {
            throw new InvalidUsageEventException("Unsupported schema version");
        }
        if (!UsageAcceptedEvent.TYPE.equals(event.type())) {
            throw new InvalidUsageEventException("Unsupported event type");
        }
        requireUuid(event.eventId(), "eventId");
        requireUuid(event.tenantId(), "tenantId");
        if (!properties.feature().equals(event.feature())) {
            throw new InvalidUsageEventException("Unsupported feature");
        }
        if (event.units() < properties.minUnits() || event.units() > properties.maxUnits()) {
            throw new InvalidUsageEventException("units must be between 1 and 100");
        }
        requireInstant(event.periodStart(), "periodStart");
        requireInstant(event.acceptedAt(), "acceptedAt");
    }

    private static void requireUuid(String value, String field) {
        try {
            UUID.fromString(value);
        } catch (RuntimeException ex) {
            throw new InvalidUsageEventException(field + " must be a UUID");
        }
    }

    private static void requireInstant(String value, String field) {
        try {
            Instant.parse(value);
        } catch (DateTimeParseException | NullPointerException ex) {
            throw new InvalidUsageEventException(field + " must be an ISO-8601 instant");
        }
    }
}
