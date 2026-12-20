package com.payrail.webhook;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.payrail.merchant.Merchant;
import com.payrail.merchant.MerchantRepository;

/**
 * Delivers due webhook events: POST the JSON to the merchant's URL with a
 * signature header. 2xx = delivered; anything else (or a timeout) = retry later
 * with exponential backoff, up to maxAttempts.
 */
@Service
public class WebhookDispatcher {

    private static final Logger log = LoggerFactory.getLogger(WebhookDispatcher.class);

    private final WebhookEventRepository events;
    private final MerchantRepository merchants;
    private final int maxAttempts;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public WebhookDispatcher(WebhookEventRepository events, MerchantRepository merchants,
                             @Value("${payrail.webhooks.max-attempts:8}") int maxAttempts) {
        this.events = events;
        this.merchants = merchants;
        this.maxAttempts = maxAttempts;
    }

    /** Returns how many events were attempted. Called by WebhookScheduler and by tests. */
    @Transactional
    public int dispatchDue() {
        List<WebhookEvent> due = events.lockDueEvents(20);
        for (WebhookEvent event : due) {
            deliver(event);
        }
        return due.size();
    }

    /** When the next pending event is due, or empty if there is nothing left to send. */
    @Transactional(readOnly = true)
    public Optional<Instant> nextDueAt() {
        return events.findFirstByStatusOrderByNextAttemptAt(WebhookEvent.Status.PENDING)
                .map(WebhookEvent::getNextAttemptAt);
    }

    private void deliver(WebhookEvent event) {
        Merchant merchant = merchants.findById(event.getMerchantId()).orElseThrow();
        if (merchant.getWebhookUrl() == null || merchant.getWebhookUrl().isBlank()) {
            event.markUndeliverable("No webhook URL configured");
            return;
        }
        long timestamp = Instant.now().getEpochSecond();
        HttpRequest request = HttpRequest.newBuilder(URI.create(merchant.getWebhookUrl()))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .header("User-Agent", "PayRail-Webhooks/1.0")
                .header("PayRail-Event-Id", event.getId().toString())
                .header("PayRail-Signature", WebhookSigner.header(merchant.getWebhookSecret(), timestamp,
                        event.getPayload()))
                .POST(HttpRequest.BodyPublishers.ofString(event.getPayload()))
                .build();
        try {
            HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() / 100 == 2) {
                event.markDelivered();
            } else {
                event.markAttemptFailed("HTTP " + response.statusCode(), maxAttempts);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            event.markAttemptFailed("Interrupted", maxAttempts);
        } catch (Exception e) {
            event.markAttemptFailed(e.getClass().getSimpleName() + ": " + e.getMessage(), maxAttempts);
        }
        log.info("Webhook {} {} -> {} (attempt {})", event.getEventType(), event.getId(), event.getStatus(),
                event.getAttempts());
    }
}
