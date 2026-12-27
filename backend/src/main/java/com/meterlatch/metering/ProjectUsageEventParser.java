package com.meterlatch.metering;

import com.meterlatch.outbox.ProjectUsageEvent;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

@Component
public class ProjectUsageEventParser {

    private final ObjectMapper objectMapper;

    public ProjectUsageEventParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** Empty when the message is not version 2, which leaves it to the version 1 validator. */
    public Optional<ProjectUsageEvent> parseIfVersion2(String payload) {
        if (payload == null || payload.isBlank()) {
            return Optional.empty();
        }
        try {
            JsonNode message = objectMapper.readTree(payload);
            if (message.path("schemaVersion").asInt(0) != ProjectUsageEvent.SCHEMA_VERSION) {
                return Optional.empty();
            }
            ProjectUsageEvent event = objectMapper.treeToValue(message, ProjectUsageEvent.class);
            requireComplete(event);
            return Optional.of(event);
        } catch (JacksonException ex) {
            throw new InvalidUsageEventException("Event payload is not a valid version 2 event", ex);
        }
    }

    private static void requireComplete(ProjectUsageEvent event) {
        boolean missing = Stream.of(event.eventId(), event.projectId(), event.customerId(), event.meterId(),
                        event.planVersionId(), event.periodStart(), event.acceptedAt())
                .anyMatch(Objects::isNull);
        if (missing) {
            throw new InvalidUsageEventException("Version 2 event is missing a field");
        }
        if (!ProjectUsageEvent.TYPE.equals(event.type())) {
            throw new InvalidUsageEventException("Unsupported event type");
        }
    }
}
