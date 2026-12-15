package com.payrail.simulation;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/** Live state of one load test. Counters are atomic because many threads update them at once. */
public class SimulationJob {

    public enum Status { RUNNING, COMPLETED, FAILED }

    public record Settings(int payments, int concurrency, double duplicateRate, double declineRate,
                           double refundRate) {
    }

    /** One invariant we checked at the end, and whether it held. */
    public record Check(String name, String expected, String actual, boolean passed) {
    }

    final UUID id = UUID.randomUUID();
    final UUID merchantId;
    final Settings settings;
    final Instant startedAt = Instant.now();
    volatile Instant finishedAt;
    volatile Status status = Status.RUNNING;
    volatile String error;
    volatile List<Check> checks = List.of();

    final AtomicInteger completed = new AtomicInteger();
    final AtomicInteger requestsSent = new AtomicInteger();
    final AtomicInteger duplicateRequests = new AtomicInteger();
    final AtomicInteger duplicatesAbsorbed = new AtomicInteger();
    final AtomicInteger approved = new AtomicInteger();
    final AtomicInteger declined = new AtomicInteger();
    final AtomicInteger technicalFailures = new AtomicInteger();
    final AtomicInteger refunds = new AtomicInteger();
    final AtomicInteger unexpectedErrors = new AtomicInteger();
    final Map<String, AtomicInteger> byAcquirer = new ConcurrentHashMap<>();
    final ConcurrentLinkedQueue<Long> payLatenciesMs = new ConcurrentLinkedQueue<>();

    SimulationJob(UUID merchantId, Settings settings) {
        this.merchantId = merchantId;
        this.settings = settings;
    }

    String tag() {
        return "Load test " + id.toString().substring(0, 8);
    }

    public SimulationView view() {
        List<Long> latencies = payLatenciesMs.stream().sorted().toList();
        Duration elapsed = Duration.between(startedAt, finishedAt == null ? Instant.now() : finishedAt);
        double seconds = Math.max(elapsed.toMillis() / 1000.0, 0.001);
        Map<String, Integer> acquirerCounts = new java.util.TreeMap<>();
        byAcquirer.forEach((k, v) -> acquirerCounts.put(k, v.get()));
        return new SimulationView(id, status, settings, completed.get(), requestsSent.get(), duplicateRequests.get(),
                duplicatesAbsorbed.get(), approved.get(), declined.get(), technicalFailures.get(), refunds.get(), unexpectedErrors.get(),
                acquirerCounts, percentile(latencies, 50), percentile(latencies, 95),
                Math.round(completed.get() / seconds * 10) / 10.0, elapsed.toMillis(), checks,
                !checks.isEmpty() && checks.stream().allMatch(Check::passed), error);
    }

    private static long percentile(List<Long> sorted, int p) {
        if (sorted.isEmpty()) {
            return 0;
        }
        int index = (int) Math.ceil(p / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.clamp(index, 0, sorted.size() - 1));
    }

    public record SimulationView(UUID id, Status status, Settings settings, int completed, int requestsSent,
                                 int duplicateRequests, int duplicatesAbsorbed, int approved, int declined,
                                 int technicalFailures, int refunds, int unexpectedErrors,
                                 Map<String, Integer> paymentsByAcquirer,
                                 long p50PayLatencyMs, long p95PayLatencyMs, double paymentsPerSecond,
                                 long elapsedMs, List<Check> checks, boolean allChecksPassed, String error) {
    }
}
