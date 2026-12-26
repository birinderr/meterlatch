package com.meterlatch.metering;

import com.meterlatch.common.MeterLatchProperties;
import com.meterlatch.outbox.UsageAcceptedEvent;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UsageEventValidatorTest {

    private final UsageEventValidator validator = new UsageEventValidator(
            JsonMapper.builder().build(),
            new MeterLatchProperties(
                    "api_calls",
                    1,
                    100,
                    8,
                    128,
                    new MeterLatchProperties.LocalSeed(false, "DocumentAPI", "unused-local-key", 100, 20, 60),
                    new MeterLatchProperties.Outbox("usage.accepted.v1"),
                    new MeterLatchProperties.Kafka("usage.accepted.dlt.v1", "meterlatch-metering-v1"),
                    new MeterLatchProperties.Relay(true, 20, 500, 15, 5000, 30),
                    new MeterLatchProperties.Reconciliation(30, 100)
            )
    );

    @Test
    void acceptsCanonicalEvent() {
        UsageAcceptedEvent event = validator.parse("""
                {
                  "schemaVersion":1,
                  "eventId":"d86d6bc5-1494-4211-a8a1-1a9a4060b92d",
                  "type":"USAGE_ACCEPTED",
                  "tenantId":"6b4a7c72-c4fa-4886-9650-9e3461ea6dcb",
                  "feature":"api_calls",
                  "units":1,
                  "periodStart":"2027-01-01T00:00:00Z",
                  "acceptedAt":"2027-01-08T10:15:30Z"
                }
                """);
        assertThat(event.eventId()).isEqualTo("d86d6bc5-1494-4211-a8a1-1a9a4060b92d");
        assertThat(event.units()).isEqualTo(1);
    }

    @Test
    void rejectsInvalidPayloads() {
        assertThatThrownBy(() -> validator.parse("{not-json"))
                .isInstanceOf(InvalidUsageEventException.class);
        assertThatThrownBy(() -> validator.parse("""
                {
                  "schemaVersion":2,
                  "eventId":"d86d6bc5-1494-4211-a8a1-1a9a4060b92d",
                  "type":"USAGE_ACCEPTED",
                  "tenantId":"6b4a7c72-c4fa-4886-9650-9e3461ea6dcb",
                  "feature":"api_calls",
                  "units":1,
                  "periodStart":"2027-01-01T00:00:00Z",
                  "acceptedAt":"2027-01-08T10:15:30Z"
                }
                """))
                .isInstanceOf(InvalidUsageEventException.class)
                .hasMessageContaining("schema version");
    }
}
