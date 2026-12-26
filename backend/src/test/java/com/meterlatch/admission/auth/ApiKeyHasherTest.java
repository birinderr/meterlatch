package com.meterlatch.admission.auth;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ApiKeyHasherTest {

    private final ApiKeyHasher hasher = new ApiKeyHasher();

    @Test
    void hashesAreStableAndMatch() {
        String hash = hasher.hash("ml_local_documentapi_demo_key_not_for_prod");

        assertThat(hash).hasSize(64);
        assertThat(hasher.matches("ml_local_documentapi_demo_key_not_for_prod", hash)).isTrue();
        assertThat(hasher.matches("other-key", hash)).isFalse();
    }
}
