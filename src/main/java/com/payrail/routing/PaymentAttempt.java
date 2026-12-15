package com.payrail.routing;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One try at one acquirer. A payment that failed over has several. */
@Entity
@Table(name = "payment_attempts")
public class PaymentAttempt {

    @Id
    private UUID id;

    @Column(name = "payment_id", nullable = false, updatable = false)
    private UUID paymentId;

    @Column(name = "merchant_id", nullable = false, updatable = false)
    private UUID merchantId;

    @Column(nullable = false, updatable = false)
    private String acquirer;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private AcquirerSimulator.Outcome outcome;

    @Column(updatable = false)
    private String error;

    @Column(name = "latency_ms", nullable = false, updatable = false)
    private int latencyMs;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected PaymentAttempt() {
    }

    public PaymentAttempt(UUID paymentId, UUID merchantId, String acquirer, AcquirerSimulator.Outcome outcome,
                          String error, int latencyMs) {
        this.id = UUID.randomUUID();
        this.paymentId = paymentId;
        this.merchantId = merchantId;
        this.acquirer = acquirer;
        this.outcome = outcome;
        this.error = error;
        this.latencyMs = latencyMs;
    }

    public UUID getId() { return id; }
    public UUID getPaymentId() { return paymentId; }
    public String getAcquirer() { return acquirer; }
    public AcquirerSimulator.Outcome getOutcome() { return outcome; }
    public String getError() { return error; }
    public int getLatencyMs() { return latencyMs; }
    public Instant getCreatedAt() { return createdAt; }
}
