package com.payrail.webhook;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;

/**
 * Transactional outbox: services call publish() INSIDE their own transaction.
 * The event row commits together with the payment/refund change, or not at all,
 * so we never notify a merchant about something that was rolled back, and never
 * lose a notification for something that was committed. Once the transaction commits,
 * WebhookScheduler wakes up and WebhookDispatcher does the actual HTTP delivery.
 */
@Service
public class WebhookPublisher {

    private final WebhookEventRepository events;
    private final ObjectMapper json;
    private final ApplicationEventPublisher spring;

    public WebhookPublisher(WebhookEventRepository events, ObjectMapper json, ApplicationEventPublisher spring) {
        this.events = events;
        this.json = json;
        this.spring = spring;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void publish(UUID merchantId, String eventType, Object data) {
        UUID eventId = UUID.randomUUID();
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("id", eventId);
        envelope.put("type", eventType);
        envelope.put("createdAt", Instant.now());
        envelope.put("data", data);
        events.save(new WebhookEvent(eventId, merchantId, eventType, json.writeValueAsString(envelope)));
        spring.publishEvent(new WebhookQueued());
    }
}
