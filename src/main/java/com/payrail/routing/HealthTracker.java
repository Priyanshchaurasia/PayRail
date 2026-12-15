package com.payrail.routing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Remembers how each acquirer has behaved recently, which is what the router
 * learns from:
 *
 *  - a sliding window of the last N technical outcomes (did the acquirer answer?)
 *  - a circuit breaker: after K failures in a row the acquirer is skipped for a
 *    cool-down period, then given one trial request ("half-open"). If that works
 *    the circuit closes again.
 *
 * Business declines (bad card) count as the acquirer WORKING, because it answered.
 */
@Component
public class HealthTracker {

    public enum Circuit { CLOSED, OPEN, HALF_OPEN }

    public record Snapshot(int attempts, int successes, double successRate, int consecutiveFailures,
                           Circuit circuit, Instant openUntil) {
    }

    private static final class State {
        final Deque<Boolean> window = new ArrayDeque<>();
        int consecutiveFailures;
        Instant openUntil;
    }

    private final Map<String, State> states = new ConcurrentHashMap<>();
    private final int windowSize;
    private final int failureThreshold;
    private final Duration coolDown;
    private final Clock clock = Clock.systemUTC();

    public HealthTracker(@Value("${payrail.routing.window-size:50}") int windowSize,
                         @Value("${payrail.routing.failure-threshold:3}") int failureThreshold,
                         @Value("${payrail.routing.cool-down:PT20S}") Duration coolDown) {
        this.windowSize = windowSize;
        this.failureThreshold = failureThreshold;
        this.coolDown = coolDown;
    }

    private State state(String acquirer) {
        return states.computeIfAbsent(acquirer, k -> new State());
    }

    public void record(String acquirer, boolean answered) {
        State s = state(acquirer);
        synchronized (s) {
            s.window.addLast(answered);
            if (s.window.size() > windowSize) {
                s.window.removeFirst();
            }
            if (answered) {
                s.consecutiveFailures = 0;
                s.openUntil = null;
            } else if (++s.consecutiveFailures >= failureThreshold) {
                s.openUntil = clock.instant().plus(coolDown);
            }
        }
    }

    public Snapshot snapshot(String acquirer) {
        State s = state(acquirer);
        synchronized (s) {
            int attempts = s.window.size();
            int successes = (int) s.window.stream().filter(b -> b).count();
            // Laplace smoothing: a new acquirer starts at 50%, not 0% or 100%.
            double rate = (successes + 1.0) / (attempts + 2.0);
            return new Snapshot(attempts, successes, rate, s.consecutiveFailures, circuit(s), s.openUntil);
        }
    }

    private Circuit circuit(State s) {
        if (s.openUntil == null) {
            return Circuit.CLOSED;
        }
        return clock.instant().isBefore(s.openUntil) ? Circuit.OPEN : Circuit.HALF_OPEN;
    }

    public void resetAll() {
        states.clear();
    }
}
