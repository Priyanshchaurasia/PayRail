package com.payrail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import com.payrail.support.IntegrationTest;

import tools.jackson.databind.JsonNode;

/** The load test itself must pass every invariant, even with flaky acquirers and misbehaving clients. */
class SimulationTest extends IntegrationTest {

    @Test
    void loadTestWithRetriesAndDoubleClicksKeepsEveryInvariant() throws Exception {
        TestMerchant m = signup("shop@example.com");
        acquirers.find("GAMMA").orElseThrow().setSuccessRate(0.5); // make one acquirer flaky

        String id = readJson(mvc.perform(post("/api/v1/simulations")
                        .header("Authorization", "Bearer " + m.apiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(toJson(Map.of("payments", 120, "concurrency", 12, "duplicateRate", 0.5,
                                "declineRate", 0.1, "refundRate", 0.3))))
                .andExpect(status().isAccepted()).andReturn()).get("id").asString();

        JsonNode result = null;
        for (int i = 0; i < 300; i++) {
            result = readJson(mvc.perform(get("/api/v1/simulations/" + id)
                    .header("Authorization", "Bearer " + m.apiKey())).andReturn());
            if (!"RUNNING".equals(result.get("status").asString())) {
                break;
            }
            Thread.sleep(100);
        }

        assertThat(result.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(result.get("completed").asInt()).isEqualTo(120);
        assertThat(result.get("duplicateRequests").asInt()).isPositive();
        assertThat(result.get("unexpectedErrors").asInt()).isZero();
        result.get("checks").forEach(c ->
                assertThat(c.get("passed").asBoolean()).as(c.get("name").asString() + " -> " + c.get("actual"))
                        .isTrue());
        assertThat(result.get("allChecksPassed").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payments", Integer.class)).isEqualTo(120);
    }
}
