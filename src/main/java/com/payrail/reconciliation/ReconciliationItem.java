package com.payrail.reconciliation;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One line of the comparison between the bank's file and our ledger. */
@Entity
@Table(name = "reconciliation_items")
public class ReconciliationItem {

    public enum Result {
        MATCHED,            // same reference, same amount on both sides
        AMOUNT_MISMATCH,    // same reference, different amount
        MISSING_IN_LEDGER,  // the bank settled money we have no record of
        MISSING_IN_BANK     // we recorded a capture the bank never settled
    }

    @Id
    private UUID id;

    @Column(name = "run_id", nullable = false, updatable = false)
    private UUID runId;

    @Column(name = "bank_reference")
    private String bankReference;

    @Column(name = "payment_id")
    private UUID paymentId;

    @Column(name = "bank_amount")
    private Long bankAmount;

    @Column(name = "ledger_amount")
    private Long ledgerAmount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Result result;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected ReconciliationItem() {
    }

    public ReconciliationItem(UUID runId, String bankReference, UUID paymentId, Long bankAmount, Long ledgerAmount,
                              Result result) {
        this.id = UUID.randomUUID();
        this.runId = runId;
        this.bankReference = bankReference;
        this.paymentId = paymentId;
        this.bankAmount = bankAmount;
        this.ledgerAmount = ledgerAmount;
        this.result = result;
    }

    public UUID getId() { return id; }
    public UUID getRunId() { return runId; }
    public String getBankReference() { return bankReference; }
    public UUID getPaymentId() { return paymentId; }
    public Long getBankAmount() { return bankAmount; }
    public Long getLedgerAmount() { return ledgerAmount; }
    public Result getResult() { return result; }
}
