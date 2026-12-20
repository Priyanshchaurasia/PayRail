package com.payrail.routing;

import java.util.Random;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.payrail.auth.ApiKeys;
import com.payrail.payment.PaymentDtos.PayRequest;

/**
 * Pretends to be the network call to an acquirer.
 *
 * 1. Technical layer: a disabled acquirer, or bad luck against its successRate,
 *    gives TECHNICAL_ERROR (timeout / 5xx). The router may then fail over.
 * 2. Business layer: if the acquirer answered, test card rules decide APPROVED or
 *    DECLINED, like Stripe/Razorpay test cards:
 *      CARD ending 0002 -> "Card declined", ending 9995 -> "Insufficient funds"
 *      UPI id starting with "fail" -> rejected, NETBANKING bank "FAIL" -> rejected
 *    A DECLINED payment is never retried on another acquirer: the card is the problem.
 */
@Component
public class AcquirerSimulator {

    public enum Outcome { APPROVED, DECLINED, TECHNICAL_ERROR }

    public record Result(Outcome outcome, String bankReference, String message, int latencyMs) {
    }

    private final Random random = new Random(); // thread-safe, and in every JRE (RandomGenerator.getDefault() is not)
    private final double latencyScale;

    /** latency-scale 0 makes the simulated network instant (used in tests). */
    public AcquirerSimulator(@Value("${payrail.routing.latency-scale:1.0}") double latencyScale) {
        this.latencyScale = latencyScale;
    }

    public Result charge(Acquirer acquirer, long amount, PayRequest req) {
        int latency = (int) (acquirer.getLatencyMs() * latencyScale);
        if (latency > 0) {
            try {
                Thread.sleep(latency + random.nextInt(Math.max(1, latency / 2)));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (!acquirer.isEnabled()) {
            return new Result(Outcome.TECHNICAL_ERROR, null, acquirer.getName() + " unavailable (connection refused)", latency);
        }
        if (random.nextDouble() >= acquirer.getSuccessRate()) {
            return new Result(Outcome.TECHNICAL_ERROR, null, acquirer.getName() + " gateway timeout", latency);
        }
        String decline = declineReason(req);
        if (decline != null) {
            return new Result(Outcome.DECLINED, null, decline, latency);
        }
        String ref = "BNK" + acquirer.getName().charAt(0) + ApiKeys.randomHex(8).toUpperCase();
        return new Result(Outcome.APPROVED, ref, null, latency);
    }

    static String declineReason(PayRequest req) {
        return switch (req.method()) {
            case "CARD" -> {
                String card = req.cardNumber() == null ? "" : req.cardNumber();
                if (card.endsWith("0002")) yield "Card declined";
                if (card.endsWith("9995")) yield "Insufficient funds";
                yield null;
            }
            case "UPI" -> req.vpa() != null && req.vpa().startsWith("fail") ? "UPI request rejected by payer" : null;
            case "NETBANKING" -> "FAIL".equalsIgnoreCase(req.bankCode()) ? "Bank authentication failed" : null;
            default -> "Unsupported method";
        };
    }
}
