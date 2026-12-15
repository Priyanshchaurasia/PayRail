package com.payrail.payment;

import org.springframework.stereotype.Component;

import com.payrail.auth.ApiKeys;
import com.payrail.payment.PaymentDtos.PayRequest;

/**
 * Stands in for a real card network / UPI switch. Behaviour is predictable so
 * the app can be demoed and tested, in the same spirit as Stripe/Razorpay test cards:
 *
 *   CARD        ending in 0002 -> declined ("Card declined")
 *               ending in 9995 -> declined ("Insufficient funds")
 *               anything else  -> approved
 *   UPI         vpa starting with "fail" -> declined, anything else approved
 *   NETBANKING  bankCode "FAIL" -> declined, anything else approved
 */
@Component
public class MockBank {

    public record Result(boolean approved, String bankReference, String declineReason) {

        static Result approve() {
            return new Result(true, "BNK" + ApiKeys.randomHex(8).toUpperCase(), null);
        }

        static Result decline(String reason) {
            return new Result(false, null, reason);
        }
    }

    public Result charge(long amount, PayRequest req) {
        return switch (req.method()) {
            case "CARD" -> {
                String card = req.cardNumber() == null ? "" : req.cardNumber();
                if (card.endsWith("0002")) yield Result.decline("Card declined");
                if (card.endsWith("9995")) yield Result.decline("Insufficient funds");
                yield Result.approve();
            }
            case "UPI" -> req.vpa() != null && req.vpa().startsWith("fail")
                    ? Result.decline("UPI request rejected by payer") : Result.approve();
            case "NETBANKING" -> "FAIL".equalsIgnoreCase(req.bankCode())
                    ? Result.decline("Bank authentication failed") : Result.approve();
            default -> Result.decline("Unsupported method");
        };
    }
}
