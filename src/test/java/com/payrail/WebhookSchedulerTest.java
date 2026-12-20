package com.payrail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

import com.payrail.support.IntegrationTest;
import com.sun.net.httpserver.HttpServer;

/**
 * The real scheduler, with nobody calling dispatchDue(). The context is closed afterwards
 * so its background thread can't touch the other tests' data.
 */
@TestPropertySource(properties = "payrail.webhooks.scheduler-enabled=true")
@DirtiesContext
class WebhookSchedulerTest extends IntegrationTest {

    @Test
    void sendsRightAfterCommitAndRetriesByItself() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpServer receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        receiver.createContext("/hooks", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(calls.incrementAndGet() == 1 ? 500 : 200, -1);
            exchange.close();
        });
        receiver.start();
        try {
            TestMerchant m = signup("shop@example.com");
            mvc.perform(put("/api/v1/merchant/webhook").header("Authorization", "Bearer " + m.apiKey())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(toJson(Map.of("url",
                                    "http://127.0.0.1:" + receiver.getAddress().getPort() + "/hooks"))))
                    .andExpect(status().isOk());
            payWithCard(createPaymentId(m, 10_000), GOOD_CARD);

            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(attempts()).isEqualTo(1));
            assertThat(eventStatus()).isEqualTo("PENDING");

            // First retry is due after 10 seconds; only the in-memory timer can trigger it.
            await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(eventStatus()).isEqualTo("DELIVERED"));
            assertThat(calls).hasValue(2);
        } finally {
            receiver.stop(0);
        }
    }

    private int attempts() {
        return jdbc.queryForObject("SELECT attempts FROM webhook_events", Integer.class);
    }

    private String eventStatus() {
        return jdbc.queryForObject("SELECT status FROM webhook_events", String.class);
    }
}
