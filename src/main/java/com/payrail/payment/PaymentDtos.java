package com.payrail.payment;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public final class PaymentDtos {

    private PaymentDtos() {
    }

    /** amount is in paise: 49900 = ₹499.00. Max ₹10,00,000 per payment. */
    public record CreatePaymentRequest(
            @Positive @Max(100_000_000L) long amount,
            @Pattern(regexp = "INR", message = "only INR is supported") String currency,
            @Size(max = 255) String description,
            @Email String customerEmail) {

        public String currencyOrDefault() {
            return currency == null ? "INR" : currency;
        }
    }

    public record PaymentResponse(UUID id, long amount, String currency, PaymentStatus status, String method,
                                  String description, String customerEmail, long feeAmount, long refundedAmount,
                                  String failureReason, String bankReference, String checkoutUrl,
                                  Instant createdAt, Instant updatedAt, Instant capturedAt,
                                  String acquirer) {

        public static PaymentResponse of(Payment p) {
            return new PaymentResponse(p.getId(), p.getAmount(), p.getCurrency(), p.getStatus(), p.getMethod(),
                    p.getDescription(), p.getCustomerEmail(), p.getFeeAmount(), p.getRefundedAmount(),
                    p.getFailureReason(), p.getBankReference(), "/checkout.html?payment=" + p.getId(),
                    p.getCreatedAt(), p.getUpdatedAt(), p.getCapturedAt(), p.getAcquirer());
        }
    }

    public record PageResponse<T>(List<T> items, int page, int size, long totalItems, int totalPages) {
    }

    /**
     * What the customer submits on the checkout page. Use one of:
     *  method=CARD + cardNumber, method=UPI + vpa (e.g. name@okbank), method=NETBANKING + bankCode.
     */
    public record PayRequest(
            @NotBlank @Pattern(regexp = "CARD|UPI|NETBANKING") String method,
            @Pattern(regexp = "\\d{12,19}", message = "must be 12-19 digits") String cardNumber,
            @Pattern(regexp = "[\\w.\\-]{2,}@[a-zA-Z]{2,}", message = "must look like name@bank") String vpa,
            @Size(max = 20) String bankCode) {
    }

    /** Public view for the checkout page: no fees or internal fields. */
    public record CheckoutView(UUID paymentId, String merchantName, long amount, String currency,
                               String description, PaymentStatus status, String failureReason, String acquirer) {
    }
}
