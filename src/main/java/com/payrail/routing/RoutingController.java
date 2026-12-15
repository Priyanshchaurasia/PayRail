package com.payrail.routing;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.payrail.auth.AuthInterceptor;
import com.payrail.common.ApiException;

/**
 * Routing dashboard API. The acquirer controls (outage switch, success rate) are a
 * DEMO feature: in a real gateway acquirers are external and these knobs wouldn't exist.
 */
@RestController
@RequestMapping("/api/v1/routing")
public class RoutingController {

    public record AcquirerView(String name, String description, boolean enabled, double configuredSuccessRate,
                               int latencyMs, double observedSuccessRate, int recentAttempts,
                               HealthTracker.Circuit circuit, Instant circuitOpenUntil) {
    }

    public record AcquirerUpdate(Boolean enabled, Double successRate) {
    }

    /** Attempts per acquirer per time bucket, for the live traffic chart. */
    public record TimelinePoint(Instant bucket, String acquirer, int attempts, int approved, int declined,
                                int technicalErrors) {
    }

    private final AcquirerRegistry registry;
    private final HealthTracker health;
    private final JdbcTemplate jdbc;

    public RoutingController(AcquirerRegistry registry, HealthTracker health, JdbcTemplate jdbc) {
        this.registry = registry;
        this.health = health;
        this.jdbc = jdbc;
    }

    @GetMapping("/acquirers")
    public List<AcquirerView> acquirers() {
        return registry.all().stream().map(this::view).toList();
    }

    @PutMapping("/acquirers/{name}")
    public AcquirerView update(@PathVariable String name, @RequestBody AcquirerUpdate update) {
        Acquirer acquirer = registry.find(name)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACQUIRER_NOT_FOUND", "No such acquirer"));
        if (update.enabled() != null) {
            acquirer.setEnabled(update.enabled());
        }
        if (update.successRate() != null) {
            acquirer.setSuccessRate(update.successRate());
        }
        return view(acquirer);
    }

    /** Puts every acquirer back to its default settings and forgets learned health. */
    @PostMapping("/reset")
    public List<AcquirerView> reset() {
        registry.resetAll();
        health.resetAll();
        return acquirers();
    }

    @GetMapping("/timeline")
    public List<TimelinePoint> timeline(@RequestAttribute(AuthInterceptor.MERCHANT_ID) UUID merchantId,
                                        @RequestParam(defaultValue = "5") int minutes,
                                        @RequestParam(defaultValue = "10") int bucketSeconds) {
        int window = Math.clamp(minutes, 1, 60);
        int bucket = Math.clamp(bucketSeconds, 1, 300);
        Instant since = Instant.now().minus(window, ChronoUnit.MINUTES);
        return jdbc.query("""
                SELECT to_timestamp(floor(extract(epoch FROM created_at) / ?) * ?) AS bucket, acquirer,
                       count(*) AS attempts,
                       count(*) FILTER (WHERE outcome = 'APPROVED') AS approved,
                       count(*) FILTER (WHERE outcome = 'DECLINED') AS declined,
                       count(*) FILTER (WHERE outcome = 'TECHNICAL_ERROR') AS errors
                FROM payment_attempts
                WHERE merchant_id = ? AND created_at >= ?
                GROUP BY 1, 2 ORDER BY 1, 2
                """, (rs, i) -> new TimelinePoint(rs.getTimestamp(1).toInstant(), rs.getString(2), rs.getInt(3),
                        rs.getInt(4), rs.getInt(5), rs.getInt(6)),
                bucket, bucket, merchantId, java.sql.Timestamp.from(since));
    }

    private AcquirerView view(Acquirer a) {
        HealthTracker.Snapshot s = health.snapshot(a.getName());
        return new AcquirerView(a.getName(), a.getDescription(), a.isEnabled(), a.getSuccessRate(), a.getLatencyMs(),
                s.successRate(), s.attempts(), s.circuit(), s.openUntil());
    }
}
