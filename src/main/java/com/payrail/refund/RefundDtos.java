package com.payrail.refund;

import java.time.Instant;
import java.util.UUID;

import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public final class RefundDtos {

    private RefundDtos() {
    }

    /** amount in paise; leave it out (null) to refund everything that is left. */
    public record CreateRefundRequest(@Positive Long amount, @Size(max = 255) String reason) {
    }

    public record RefundResponse(UUID id, UUID paymentId, long amount, RefundStatus status, String reason,
                                 Instant createdAt) {

        public static RefundResponse of(Refund r) {
            return new RefundResponse(r.getId(), r.getPaymentId(), r.getAmount(), r.getStatus(), r.getReason(),
                    r.getCreatedAt());
        }
    }
}
