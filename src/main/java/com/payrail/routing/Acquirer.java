package com.payrail.routing;

/**
 * A simulated acquiring bank (the bank that actually processes card/UPI payments
 * for a gateway). Real gateways connect to several acquirers; PayRail has three.
 *
 * successRate = chance the acquirer answers at all (technical health).
 * A healthy acquirer can still DECLINE a payment for business reasons (bad card).
 */
public class Acquirer {

    private final String name;
    private final String description;
    private final double defaultSuccessRate;
    private final int defaultLatencyMs;

    private volatile boolean enabled = true;
    private volatile double successRate;
    private volatile int latencyMs;

    public Acquirer(String name, String description, double successRate, int latencyMs) {
        this.name = name;
        this.description = description;
        this.defaultSuccessRate = successRate;
        this.defaultLatencyMs = latencyMs;
        reset();
    }

    public final void reset() {
        this.enabled = true;
        this.successRate = defaultSuccessRate;
        this.latencyMs = defaultLatencyMs;
    }

    public String getName() { return name; }
    public String getDescription() { return description; }
    public boolean isEnabled() { return enabled; }
    public double getSuccessRate() { return successRate; }
    public int getLatencyMs() { return latencyMs; }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public void setSuccessRate(double successRate) {
        this.successRate = Math.clamp(successRate, 0.0, 1.0);
    }

    public void setLatencyMs(int latencyMs) { this.latencyMs = Math.max(0, latencyMs); }
}
