package com.payrail.routing;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.payrail.payment.PaymentDtos.PayRequest;

/**
 * Sends one payment to acquirers in the router's order, failing over on
 * technical errors (max 3 tries). Every attempt is saved and fed back into
 * the health tracker, so the next payment benefits from what this one learned.
 */
@Service
public class RoutingService {

    public static final int MAX_ATTEMPTS = 3;

    /** Final answer for the payment plus the attempts that led to it. */
    public record Routed(AcquirerSimulator.Outcome outcome, String acquirer, String bankReference, String message,
                         List<PaymentAttempt> attempts) {
    }

    private final Router router;
    private final AcquirerSimulator simulator;
    private final HealthTracker health;
    private final PaymentAttemptRepository attempts;

    public RoutingService(Router router, AcquirerSimulator simulator, HealthTracker health,
                          PaymentAttemptRepository attempts) {
        this.router = router;
        this.simulator = simulator;
        this.health = health;
        this.attempts = attempts;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Routed route(UUID paymentId, UUID merchantId, long amount, PayRequest req) {
        List<PaymentAttempt> tried = new ArrayList<>();
        AcquirerSimulator.Result last = null;
        Acquirer lastAcquirer = null;
        for (Acquirer acquirer : router.rank()) {
            if (tried.size() == MAX_ATTEMPTS) {
                break;
            }
            last = simulator.charge(acquirer, amount, req);
            lastAcquirer = acquirer;
            boolean answered = last.outcome() != AcquirerSimulator.Outcome.TECHNICAL_ERROR;
            health.record(acquirer.getName(), answered);
            tried.add(attempts.save(new PaymentAttempt(paymentId, merchantId, acquirer.getName(), last.outcome(),
                    last.message(), last.latencyMs())));
            if (answered) {
                break; // approved or declined: either way the acquirer gave a final answer
            }
        }
        if (last == null || last.outcome() == AcquirerSimulator.Outcome.TECHNICAL_ERROR) {
            return new Routed(AcquirerSimulator.Outcome.TECHNICAL_ERROR, lastAcquirer == null ? null : lastAcquirer.getName(),
                    null, "All acquirers unavailable, please try again", tried);
        }
        return new Routed(last.outcome(), lastAcquirer.getName(), last.bankReference(), last.message(), tried);
    }
}
