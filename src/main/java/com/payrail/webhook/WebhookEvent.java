package com.payrail.webhook;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One row of the webhook outbox: an event waiting to be (or already) delivered to a merchant. */
@Entity
@Table(name = "webhook_events")
public class WebhookEvent {

    public enum Status { PENDING, DELIVERED, FAILED }

    @Id
    private UUID id;

    @Column(name = "merchant_id", nullable = false, updatable = false)
    private UUID merchantId;

    @Column(name = "event_type", nullable = false, updatable = false)
    private String eventType;

    /** Stored as JSONB in Postgres; here it's the exact JSON text we will send. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, updatable = false)
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.PENDING;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt = Instant.now();

    @Column(name = "last_error")
    private String lastError;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "delivered_at")
    private Instant deliveredAt;

    protected WebhookEvent() {
    }

    public WebhookEvent(UUID id, UUID merchantId, String eventType, String payload) {
        this.id = id;
        this.merchantId = merchantId;
        this.eventType = eventType;
        this.payload = payload;
    }

    void markDelivered() {
        this.attempts++;
        this.status = Status.DELIVERED;
        this.deliveredAt = Instant.now();
        this.lastError = null;
    }

    /** Exponential backoff: 10s, 20s, 40s, 80s ... capped at 1 hour; gives up after maxAttempts. */
    void markAttemptFailed(String error, int maxAttempts) {
        this.attempts++;
        this.lastError = error.length() > 500 ? error.substring(0, 500) : error;
        if (attempts >= maxAttempts) {
            this.status = Status.FAILED;
        } else {
            long delaySeconds = Math.min(3600, 10L << (attempts - 1));
            this.nextAttemptAt = Instant.now().plusSeconds(delaySeconds);
        }
    }

    void markUndeliverable(String reason) {
        this.status = Status.FAILED;
        this.lastError = reason;
    }

    /** Manual retry from the dashboard. */
    void requeue() {
        this.status = Status.PENDING;
        this.nextAttemptAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getMerchantId() { return merchantId; }
    public String getEventType() { return eventType; }
    public String getPayload() { return payload; }
    public Status getStatus() { return status; }
    public int getAttempts() { return attempts; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }
    public String getLastError() { return lastError; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getDeliveredAt() { return deliveredAt; }
}
