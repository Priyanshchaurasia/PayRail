package com.payrail.payment;

import java.time.Instant;
import java.util.UUID;

import org.springframework.http.HttpStatus;

import com.payrail.common.ApiException;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

@Entity
@Table(name = "payments")
public class Payment {

    @Id
    private UUID id;

    @Column(name = "merchant_id", nullable = false, updatable = false)
    private UUID merchantId;

    @Column(nullable = false, updatable = false)
    private long amount;

    @JdbcTypeCode(SqlTypes.CHAR) // the column is CHAR(3), e.g. "INR"
    @Column(nullable = false, length = 3)
    private String currency = "INR";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PaymentStatus status = PaymentStatus.CREATED;

    private String method;
    private String description;

    @Column(name = "customer_email")
    private String customerEmail;

    @Column(name = "fee_amount", nullable = false)
    private long feeAmount;

    @Column(name = "refunded_amount", nullable = false)
    private long refundedAmount;

    @Column(name = "failure_reason")
    private String failureReason;

    @Column(name = "bank_reference", unique = true)
    private String bankReference;

    @Column(name = "captured_at")
    private Instant capturedAt;

    /** Which acquiring bank processed (or last tried) this payment. */
    private String acquirer;

    /** Optimistic locking: Hibernate adds "WHERE version = ?" to every UPDATE of this row. */
    @Version
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected Payment() {
    }

    public Payment(UUID merchantId, long amount, String currency, String description, String customerEmail) {
        this.id = UUID.randomUUID();
        this.merchantId = merchantId;
        this.amount = amount;
        this.currency = currency;
        this.description = description;
        this.customerEmail = customerEmail;
    }

    @PreUpdate
    void touch() {
        this.updatedAt = Instant.now();
    }

    private void moveTo(PaymentStatus next) {
        if (!status.canMoveTo(next)) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_STATE",
                    "Payment is " + status + " and cannot become " + next);
        }
        this.status = next;
    }

    public void startProcessing(String method) {
        moveTo(PaymentStatus.PROCESSING);
        this.method = method;
    }

    public void markSucceeded(String bankReference, long feeAmount, String acquirer) {
        moveTo(PaymentStatus.SUCCEEDED);
        this.acquirer = acquirer;
        this.bankReference = bankReference;
        this.feeAmount = feeAmount;
        this.capturedAt = Instant.now();
    }

    public void markFailed(String reason, String acquirer) {
        moveTo(PaymentStatus.FAILED);
        this.acquirer = acquirer;
        this.failureReason = reason;
    }

    public long refundableAmount() {
        return amount - refundedAmount;
    }

    public void addRefund(long refundAmount) {
        if (!status.isRefundable()) {
            throw new ApiException(HttpStatus.CONFLICT, "NOT_REFUNDABLE",
                    "Only succeeded payments can be refunded (status is " + status + ")");
        }
        if (refundAmount > refundableAmount()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "REFUND_EXCEEDS_PAYMENT",
                    "Refund of " + refundAmount + " exceeds refundable amount " + refundableAmount());
        }
        this.refundedAmount += refundAmount;
        moveTo(refundedAmount == amount ? PaymentStatus.REFUNDED : PaymentStatus.PARTIALLY_REFUNDED);
    }

    public UUID getId() { return id; }
    public UUID getMerchantId() { return merchantId; }
    public long getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public PaymentStatus getStatus() { return status; }
    public String getMethod() { return method; }
    public String getDescription() { return description; }
    public String getCustomerEmail() { return customerEmail; }
    public long getFeeAmount() { return feeAmount; }
    public long getRefundedAmount() { return refundedAmount; }
    public String getFailureReason() { return failureReason; }
    public String getBankReference() { return bankReference; }
    public Instant getCapturedAt() { return capturedAt; }
    public String getAcquirer() { return acquirer; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
