package com.meterlatch.examples.docapi;

import com.meterlatch.client.AdmitResult;
import com.meterlatch.client.MeterLatchClient;
import com.meterlatch.client.MeterLatchUnavailableException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "docapi.meterlatch-key=unused-in-this-test",
        "docapi.customers=test-token-for-ana=ana,test-token-for-ben=ben"
})
@AutoConfigureMockMvc
class TextControllerTest {

    private static final Instant RESET = Instant.now().plus(Duration.ofDays(3));

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private UsageGate usage;

    @Test
    void analysesTheTextOnceItIsCounted() throws Exception {
        answer(new AdmitResult.Accepted("d-1", 3, 1, 2, RESET, false));

        analyze("test-token-for-ben", "one two\\nthree")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analysis.words").value(3))
                .andExpect(jsonPath("$.analysis.characters").value(13))
                .andExpect(jsonPath("$.analysis.lines").value(2))
                .andExpect(jsonPath("$.remainingThisMonth").value(2));

        verify(usage).admit(eq("ben"), eq("document_analyses"), eq(1),
                eq(TextController.operationId("request-1", "one two\nthree")));
    }

    @Test
    void refusalsReachTheCustomerWithoutAnAnalysis() throws Exception {
        answer(new AdmitResult.QuotaExceeded(RESET));
        analyze("test-token-for-ana", "hello").andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("MONTHLY_LIMIT_REACHED"))
                .andExpect(jsonPath("$.analysis").doesNotExist())
                .andExpect(header().exists("Retry-After"));

        answer(new AdmitResult.RateLimited(Duration.ofSeconds(7)));
        analyze("test-token-for-ana", "hello").andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_FAST"))
                .andExpect(header().string("Retry-After", "7"));
    }

    @Test
    void withoutAnAnswerFromMeterLatchNoWorkIsDone() throws Exception {
        MeterLatchClient unreachable =
                MeterLatchClient.builder("http://localhost:1", "unused").maxAttempts(1).build();
        when(usage.admit(any(), any(), anyInt(), any())).thenThrow(catchThrowableOfType(
                MeterLatchUnavailableException.class, () -> unreachable.admit("ana", "m", 1, "operation-1")));

        analyze("test-token-for-ana", "hello").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("TRY_AGAIN"))
                .andExpect(jsonPath("$.analysis").doesNotExist());
    }

    @Test
    void badRequestsAndUnknownTokensAreNeverCounted() throws Exception {
        analyze("test-token-for-ana", "  ").andExpect(status().isBadRequest());
        analyze("test-token-for-ana", "x".repeat(20_001)).andExpect(status().isBadRequest());
        analyze("not-a-known-token", "hello").andExpect(status().isUnauthorized());
        mvc.perform(post("/v1/text/analyze").contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"hi\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(usage);
    }

    @Test
    void differentTextIsDifferentWorkEvenWithTheSameKey() {
        String first = TextController.operationId("request-1", "hello");

        assertThat(first).isEqualTo(TextController.operationId("request-1", "hello")).hasSizeLessThanOrEqualTo(128);
        assertThat(first).isNotEqualTo(TextController.operationId("request-1", "other"));
        assertThat(first).isNotEqualTo(TextController.operationId("request-2", "hello"));
    }

    private void answer(AdmitResult result) {
        when(usage.admit(any(), any(), anyInt(), any())).thenReturn(result);
    }

    private ResultActions analyze(String token, String text) throws Exception {
        return mvc.perform(post("/v1/text/analyze")
                .header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", "request-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"" + text + "\"}"));
    }
}
