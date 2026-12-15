package com.payrail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import com.payrail.support.IntegrationTest;
import com.payrail.webhook.WebhookDispatcher;
import com.payrail.webhook.WebhookSigner;
import com.sun.net.httpserver.HttpServer;

/** Runs a tiny HTTP server that plays the merchant's webhook endpoint. */
class WebhookTest extends IntegrationTest {

    record Received(String body, String signature) {
    }

    @Autowired
    WebhookDispatcher dispatcher;

    HttpServer receiver;
    final List<Received> received = new CopyOnWriteArrayList<>();
    final AtomicInteger responseCode = new AtomicInteger(200);

    @BeforeEach
    void startReceiver() throws IOException {
        receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        receiver.createContext("/hooks", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            received.add(new Received(body, exchange.getRequestHeaders().getFirst("PayRail-Signature")));
            exchange.sendResponseHeaders(responseCode.get(), -1);
            exchange.close();
        });
        receiver.start();
    }

    @AfterEach
    void stopReceiver() {
        receiver.stop(0);
    }

    private String receiverUrl() {
        return "http://127.0.0.1:" + receiver.getAddress().getPort() + "/hooks";
    }

    private String webhookSecret(TestMerchant m) throws Exception {
        return readJson(mvc.perform(put("/api/v1/merchant/webhook")
                        .header("Authorization", "Bearer " + m.apiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(toJson(Map.of("url", receiverUrl()))))
                .andExpect(status().isOk()).andReturn()).get("webhookSecret").asString();
    }

    @Test
    void successfulPaymentSendsSignedWebhook() throws Exception {
        TestMerchant m = signup("shop@example.com");
        String secret = webhookSecret(m);
        UUID paymentId = createPaymentId(m, 10_000);
        payWithCard(paymentId, GOOD_CARD);

        assertThat(dispatcher.dispatchDue()).isEqualTo(1);

        assertThat(received).hasSize(1);
        Received hook = received.getFirst();
        assertThat(json.readTree(hook.body()).get("type").asString()).isEqualTo("payment.succeeded");
        assertThat(json.readTree(hook.body()).get("data").get("id").asString()).isEqualTo(paymentId.toString());

        // Verify the signature exactly the way a merchant would.
        String timestamp = hook.signature().split(",")[0].substring(2);
        String expected = "t=" + timestamp + ",v1=" + WebhookSigner.hmac(secret, timestamp + "." + hook.body());
        assertThat(hook.signature()).isEqualTo(expected);

        mvc.perform(get("/api/v1/webhooks/events").header("Authorization", "Bearer " + m.apiKey()))
                .andExpect(jsonPath("$[0].status").value("DELIVERED"))
                .andExpect(jsonPath("$[0].attempts").value(1));
    }

    @Test
    void failedDeliveryIsRetriedLaterWithBackoff() throws Exception {
        TestMerchant m = signup("shop@example.com");
        webhookSecret(m);
        responseCode.set(500);
        payWithCard(createPaymentId(m, 10_000), GOOD_CARD);

        dispatcher.dispatchDue();

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT status, attempts, last_error, next_attempt_at > now() AS later FROM webhook_events");
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("attempts")).isEqualTo(1);
        assertThat(row.get("last_error")).isEqualTo("HTTP 500");
        assertThat(row.get("later")).isEqualTo(true);
        // Not due yet, so a second run sends nothing.
        assertThat(dispatcher.dispatchDue()).isZero();
    }

    @Test
    void failedAndRefundEventsArePublished() throws Exception {
        TestMerchant m = signup("shop@example.com");
        webhookSecret(m);
        payWithCard(createPaymentId(m, 10_000), DECLINED_CARD);
        UUID paid = createPaymentId(m, 10_000);
        payWithCard(paid, GOOD_CARD);
        refund(m, paid, 5_000L);

        dispatcher.dispatchDue();

        assertThat(received.stream().map(r -> json.readTree(r.body()).get("type").asString()))
                .containsExactlyInAnyOrder("payment.failed", "payment.succeeded", "refund.succeeded");
    }

    @Test
    void eventsWithoutWebhookUrlAreMarkedFailedAndCanBeRetried() throws Exception {
        TestMerchant m = signup("shop@example.com");
        payWithCard(createPaymentId(m, 10_000), GOOD_CARD);
        dispatcher.dispatchDue();

        String eventId = readJson(mvc.perform(get("/api/v1/webhooks/events")
                        .header("Authorization", "Bearer " + m.apiKey()))
                .andExpect(jsonPath("$[0].status").value("FAILED"))
                .andReturn()).get(0).get("id").asString();

        webhookSecret(m); // now configure the URL
        mvc.perform(post("/api/v1/webhooks/events/" + eventId + "/retry").header("Authorization", "Bearer " + m.apiKey()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"));
        dispatcher.dispatchDue();
        assertThat(received).hasSize(1);
    }

    @Test
    void webhookUrlMustBeHttp() throws Exception {
        TestMerchant m = signup("shop@example.com");
        mvc.perform(put("/api/v1/merchant/webhook").header("Authorization", "Bearer " + m.apiKey())
                        .contentType(MediaType.APPLICATION_JSON).content(toJson(Map.of("url", "file:///etc/passwd"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_URL"));
    }
}
