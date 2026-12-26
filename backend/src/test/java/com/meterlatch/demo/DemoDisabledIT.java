package com.meterlatch.demo;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

@TestPropertySource(properties = "meterlatch.demo.enabled=false")
class DemoDisabledIT extends DemoTestSupport {

    @Test
    void demoEndpointsDoNotExistUnlessEnabled() {
        assertThat(requestSession("NORMAL").status()).isEqualTo(404);
    }
}
