package com.payrail.payment;

import java.util.EnumSet;
import java.util.Set;

/**
 * The payment state machine. canMoveTo() is the single source of truth for
 * which transitions are legal, so no code path can, say, refund a FAILED payment.
 *
 *   CREATED -> PROCESSING -> SUCCEEDED -> PARTIALLY_REFUNDED -> REFUNDED
 *                         \-> FAILED
 */
public enum PaymentStatus {
    CREATED, PROCESSING, SUCCEEDED, FAILED, PARTIALLY_REFUNDED, REFUNDED;

    public boolean canMoveTo(PaymentStatus next) {
        return allowedNext().contains(next);
    }

    private Set<PaymentStatus> allowedNext() {
        return switch (this) {
            case CREATED -> EnumSet.of(PROCESSING);
            case PROCESSING -> EnumSet.of(SUCCEEDED, FAILED);
            case SUCCEEDED -> EnumSet.of(PARTIALLY_REFUNDED, REFUNDED);
            case PARTIALLY_REFUNDED -> EnumSet.of(PARTIALLY_REFUNDED, REFUNDED);
            case FAILED, REFUNDED -> EnumSet.noneOf(PaymentStatus.class);
        };
    }

    public boolean isRefundable() {
        return this == SUCCEEDED || this == PARTIALLY_REFUNDED;
    }
}
