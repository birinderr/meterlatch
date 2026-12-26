package com.meterlatch.admission;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RequestFingerprintTest {

    @Test
    void sameFeatureAndUnitsProduceSameFingerprint() {
        assertThat(RequestFingerprint.of("api_calls", 1))
                .isEqualTo(RequestFingerprint.of("api_calls", 1));
    }

    @Test
    void changedUnitsProduceDifferentFingerprint() {
        assertThat(RequestFingerprint.of("api_calls", 1))
                .isNotEqualTo(RequestFingerprint.of("api_calls", 2));
    }
}
