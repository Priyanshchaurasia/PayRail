package com.payrail.reconciliation;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "reconciliation_runs")
public class ReconciliationRun {

    public enum Status { RUNNING, COMPLETED, FAILED }

    @Id
    private UUID id;

    @Column(name = "merchant_id", updatable = false)
    private UUID merchantId;

    @Column(name = "settlement_date", nullable = false, updatable = false)
    private LocalDate settlementDate;

    @Column(name = "file_name", nullable = false, updatable = false)
    private String fileName;

    @Column(name = "total_records", nullable = false)
    private int totalRecords;

    @Column(name = "matched_count", nullable = false)
    private int matchedCount;

    @Column(name = "mismatched_count", nullable = false)
    private int mismatchedCount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.RUNNING;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected ReconciliationRun() {
    }

    public ReconciliationRun(UUID merchantId, LocalDate settlementDate, String fileName) {
        this.id = UUID.randomUUID();
        this.merchantId = merchantId;
        this.settlementDate = settlementDate;
        this.fileName = fileName;
    }

    void complete(int totalRecords, int matched, int mismatched) {
        this.totalRecords = totalRecords;
        this.matchedCount = matched;
        this.mismatchedCount = mismatched;
        this.status = Status.COMPLETED;
    }

    public UUID getId() { return id; }
    public UUID getMerchantId() { return merchantId; }
    public LocalDate getSettlementDate() { return settlementDate; }
    public String getFileName() { return fileName; }
    public int getTotalRecords() { return totalRecords; }
    public int getMatchedCount() { return matchedCount; }
    public int getMismatchedCount() { return mismatchedCount; }
    public Status getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
}
