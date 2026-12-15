package com.payrail.routing;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.random.RandomGenerator;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Decides the ORDER in which to try acquirers for a payment.
 *
 * "Explore / exploit", the idea behind success-rate based routing:
 *  - exploit (most of the time): best recent success rate first; ties go to the faster acquirer
 *  - explore (a small % of payments): put a random healthy acquirer first, so we keep
 *    learning about acquirers that recovered and don't starve them of traffic
 *  - acquirers whose circuit is OPEN go to the back of the list (only used as a last resort)
 */
@Component
public class Router {

    private final AcquirerRegistry registry;
    private final HealthTracker health;
    private final double explorationRate;
    private final RandomGenerator random;

    public Router(AcquirerRegistry registry, HealthTracker health,
                  @Value("${payrail.routing.exploration-rate:0.1}") double explorationRate) {
        this.registry = registry;
        this.health = health;
        this.explorationRate = explorationRate;
        this.random = RandomGenerator.getDefault();
    }

    public List<Acquirer> rank() {
        List<Acquirer> available = new ArrayList<>();
        List<Acquirer> tripped = new ArrayList<>();
        for (Acquirer a : registry.all()) {
            (health.snapshot(a.getName()).circuit() == HealthTracker.Circuit.OPEN ? tripped : available).add(a);
        }
        available.sort(Comparator
                .comparingDouble((Acquirer a) -> -health.snapshot(a.getName()).successRate())
                .thenComparingInt(Acquirer::getLatencyMs));

        if (available.size() > 1 && random.nextDouble() < explorationRate) {
            Acquirer explore = available.remove(1 + random.nextInt(available.size() - 1));
            available.addFirst(explore);
        }
        available.addAll(tripped);
        return available;
    }
}
