package com.payrail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import com.payrail.support.IntegrationTest;

class RoutingTest extends IntegrationTest {

    private List<String> attemptsFor(UUID paymentId) {
        return jdbc.queryForList(
                "SELECT acquirer || ':' || outcome FROM payment_attempts WHERE payment_id = ? ORDER BY created_at",
                String.class, paymentId);
    }

    private void setAcquirer(TestMerchant m, String name, Map<String, Object> body) throws Exception {
        mvc.perform(put("/api/v1/routing/acquirers/" + name).header("Authorization", "Bearer " + m.apiKey())
                        .contentType(MediaType.APPLICATION_JSON).content(toJson(body)))
                .andExpect(status().isOk());
    }

    @Test
    void healthyPaymentUsesOneAcquirerAndRecordsIt() throws Exception {
        TestMerchant m = signup("shop@example.com");
        UUID id = createPaymentId(m, 10_000);
        payWithCard(id, GOOD_CARD).andExpect(jsonPath("$.status").value("SUCCEEDED"));

        assertThat(attemptsFor(id)).hasSize(1);
        assertThat(attemptsFor(id).getFirst()).endsWith(":APPROVED");
        mvc.perform(get("/api/v1/payments/" + id).header("Authorization", "Bearer " + m.apiKey()))
                .andExpect(jsonPath("$.acquirer").isNotEmpty());
    }

    @Test
    void failsOverWhenTheFirstAcquirerIsDown() throws Exception {
        TestMerchant m = signup("shop@example.com");
        // All equally healthy, so the router picks the fastest first: GAMMA. Take it down.
        setAcquirer(m, "GAMMA", Map.of("enabled", false));

        UUID id = createPaymentId(m, 10_000);
        payWithCard(id, GOOD_CARD).andExpect(jsonPath("$.status").value("SUCCEEDED"));

        assertThat(attemptsFor(id)).containsExactly("GAMMA:TECHNICAL_ERROR", "BETA:APPROVED");
        assertThat(merchantBalance(m)).isEqualTo(9_800); // money moved exactly once
    }

    @Test
    void circuitBreakerOpensAfterRepeatedFailuresAndClosesWhenTheAcquirerRecovers() throws Exception {
        TestMerchant m = signup("shop@example.com");
        for (String name : List.of("ALPHA", "BETA", "GAMMA")) {
            setAcquirer(m, name, Map.of("enabled", false));
        }
        for (int i = 0; i < 3; i++) {
            payWithCard(createPaymentId(m, 1_000), GOOD_CARD); // every acquirer fails 3 times in a row
        }
        mvc.perform(get("/api/v1/routing/acquirers").header("Authorization", "Bearer " + m.apiKey()))
                .andExpect(jsonPath("$[*].circuit").value(org.hamcrest.Matchers.everyItem(
                        org.hamcrest.Matchers.is("OPEN"))));

        // BETA comes back. Open circuits are still tried as a last resort, so the payment
        // succeeds, and BETA's success closes its circuit again.
        setAcquirer(m, "BETA", Map.of("enabled", true));
        UUID id = createPaymentId(m, 1_000);
        payWithCard(id, GOOD_CARD).andExpect(jsonPath("$.status").value("SUCCEEDED"));
        mvc.perform(get("/api/v1/routing/acquirers").header("Authorization", "Bearer " + m.apiKey()))
                .andExpect(jsonPath("$[?(@.name == 'BETA')].circuit").value("CLOSED"));
    }

    @Test
    void routerPrefersTheAcquirerWithTheBestRecentSuccessRate() throws Exception {
        TestMerchant m = signup("shop@example.com");
        // GAMMA is fastest but flaky (it answers 0% of the time now); BETA is perfect.
        setAcquirer(m, "GAMMA", Map.of("successRate", 0.0));
        for (int i = 0; i < 6; i++) {
            payWithCard(createPaymentId(m, 1_000), GOOD_CARD);
        }
        Integer gammaFirstTries = jdbc.queryForObject(
                "SELECT count(*) FROM payment_attempts WHERE acquirer = 'GAMMA'", Integer.class);
        assertThat(gammaFirstTries).isLessThanOrEqualTo(3); // learned quickly, then stopped trying it
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payments WHERE status = 'SUCCEEDED'", Integer.class))
                .isEqualTo(6);
    }

    @Test
    void cardDeclineIsNotRetriedOnAnotherAcquirer() throws Exception {
        TestMerchant m = signup("shop@example.com");
        UUID id = createPaymentId(m, 10_000);
        payWithCard(id, DECLINED_CARD).andExpect(jsonPath("$.status").value("FAILED"));
        assertThat(attemptsFor(id)).hasSize(1).first().asString().endsWith(":DECLINED");
    }

    @Test
    void whenEveryAcquirerIsDownThePaymentFailsCleanly() throws Exception {
        TestMerchant m = signup("shop@example.com");
        for (String name : List.of("ALPHA", "BETA", "GAMMA")) {
            setAcquirer(m, name, Map.of("enabled", false));
        }
        UUID id = createPaymentId(m, 10_000);
        payWithCard(id, GOOD_CARD)
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.failureReason").value("All acquirers unavailable, please try again"));
        assertThat(attemptsFor(id)).hasSize(3);
        assertThat(merchantBalance(m)).isZero();
    }

    @Test
    void timelineGroupsAttemptsByAcquirer() throws Exception {
        TestMerchant m = signup("shop@example.com");
        setAcquirer(m, "GAMMA", Map.of("enabled", false));
        payWithCard(createPaymentId(m, 1_000), GOOD_CARD);
        mvc.perform(get("/api/v1/routing/timeline").header("Authorization", "Bearer " + m.apiKey()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.acquirer == 'GAMMA')].technicalErrors").value(1))
                .andExpect(jsonPath("$[?(@.acquirer == 'BETA')].approved").value(1));
    }
}
