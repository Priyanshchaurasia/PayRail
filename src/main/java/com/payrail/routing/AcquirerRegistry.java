package com.payrail.routing;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

/** The three simulated acquirers. Lives in memory: it's simulation config, not business data. */
@Component
public class AcquirerRegistry {

    private final Map<String, Acquirer> acquirers = new LinkedHashMap<>();

    public AcquirerRegistry() {
        add(new Acquirer("ALPHA", "Reliable but slower", 0.97, 90));
        add(new Acquirer("BETA", "Fast, mostly reliable", 0.92, 45));
        add(new Acquirer("GAMMA", "Fastest, least reliable", 0.80, 25));
    }

    private void add(Acquirer a) {
        acquirers.put(a.getName(), a);
    }

    public List<Acquirer> all() {
        return List.copyOf(acquirers.values());
    }

    public Optional<Acquirer> find(String name) {
        return Optional.ofNullable(acquirers.get(name == null ? null : name.toUpperCase()));
    }

    public void resetAll() {
        acquirers.values().forEach(Acquirer::reset);
    }
}
