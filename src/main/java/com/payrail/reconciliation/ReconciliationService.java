package com.payrail.reconciliation;

import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.payrail.common.ApiException;
import com.payrail.reconciliation.ReconciliationItem.Result;

/**
 * Compares the bank's settlement file for one day with the payments we captured
 * that day (by bank_reference) and records every difference.
 *
 * This is how finance teams find money that went missing between systems:
 * a capture the bank never settled, a settlement we have no record of, or
 * the same payment with two different amounts.
 */
@Service
public class ReconciliationService {

    public record RunView(UUID id, LocalDate settlementDate, String fileName, int totalRecords, int matchedCount,
                          int mismatchedCount, ReconciliationRun.Status status, Instant createdAt,
                          List<ItemView> items) {
    }

    public record ItemView(String bankReference, UUID paymentId, Long bankAmount, Long ledgerAmount,
                           Result result) {
    }

    /** One captured payment on our side. */
    record Captured(UUID paymentId, String bankReference, long amount) {
    }

    private final ReconciliationRunRepository runs;
    private final ReconciliationItemRepository items;
    private final JdbcTemplate jdbc;

    public ReconciliationService(ReconciliationRunRepository runs, ReconciliationItemRepository items,
                                 JdbcTemplate jdbc) {
        this.runs = runs;
        this.items = items;
        this.jdbc = jdbc;
    }

    @Transactional
    public RunView run(UUID merchantId, LocalDate date, String fileName, InputStream file) {
        Map<String, Long> bank = SettlementFile.parse(file);
        Map<String, Captured> ours = new HashMap<>();
        for (Captured c : capturedOn(merchantId, date)) {
            ours.put(c.bankReference(), c);
        }

        ReconciliationRun run = runs.save(new ReconciliationRun(merchantId, date,
                fileName == null ? "settlement.csv" : fileName));
        List<ReconciliationItem> results = new ArrayList<>();

        // Walk the bank file: each row is matched, mismatched, or unknown to us.
        bank.forEach((reference, bankAmount) -> {
            Captured c = ours.remove(reference);
            if (c == null) {
                results.add(new ReconciliationItem(run.getId(), reference, null, bankAmount, null,
                        Result.MISSING_IN_LEDGER));
            } else {
                Result r = c.amount() == bankAmount ? Result.MATCHED : Result.AMOUNT_MISMATCH;
                results.add(new ReconciliationItem(run.getId(), reference, c.paymentId(), bankAmount, c.amount(), r));
            }
        });
        // Whatever is left on our side never showed up in the bank's file.
        ours.values().forEach(c -> results.add(new ReconciliationItem(run.getId(), c.bankReference(),
                c.paymentId(), null, c.amount(), Result.MISSING_IN_BANK)));

        items.saveAll(results);
        int matched = (int) results.stream().filter(i -> i.getResult() == Result.MATCHED).count();
        run.complete(results.size(), matched, results.size() - matched);
        return view(run, results);
    }

    @Transactional(readOnly = true)
    public List<RunView> list(UUID merchantId) {
        return runs.findTop20ByMerchantIdOrderByCreatedAtDesc(merchantId).stream()
                .map(r -> view(r, List.of())).toList();
    }

    @Transactional(readOnly = true)
    public RunView get(UUID merchantId, UUID runId) {
        ReconciliationRun run = runs.findByIdAndMerchantId(runId, merchantId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RUN_NOT_FOUND", "No such run"));
        return view(run, items.findByRunIdOrderByResultAscBankReferenceAsc(runId));
    }

    /**
     * DEMO HELPER: builds a settlement file for the day as a bank might send it,
     * with deliberate problems so the reconciliation has something to find:
     * the first payment's amount is ₹1 short, the last payment is left out
     * (if there are 3 or more), and one unknown reference is added.
     */
    @Transactional(readOnly = true)
    public String sampleSettlementCsv(UUID merchantId, LocalDate date) {
        List<Captured> captured = capturedOn(merchantId, date);
        StringBuilder csv = new StringBuilder(SettlementFile.HEADER).append('\n');
        for (int i = 0; i < captured.size(); i++) {
            Captured c = captured.get(i);
            if (i == captured.size() - 1 && captured.size() >= 3) {
                continue; // MISSING_IN_BANK
            }
            long amount = i == 0 && c.amount() > 100 ? c.amount() - 100 : c.amount(); // AMOUNT_MISMATCH
            csv.append(c.bankReference()).append(',').append(amount).append('\n');
        }
        csv.append("BNKUNKNOWN0001,50000\n"); // MISSING_IN_LEDGER
        return csv.toString();
    }

    private List<Captured> capturedOn(UUID merchantId, LocalDate date) {
        Instant from = date.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant to = date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        return jdbc.query("""
                SELECT id, bank_reference, amount FROM payments
                WHERE merchant_id = ? AND bank_reference IS NOT NULL
                  AND captured_at >= ? AND captured_at < ?
                ORDER BY captured_at
                """, (rs, i) -> new Captured(rs.getObject(1, UUID.class), rs.getString(2), rs.getLong(3)),
                merchantId, java.sql.Timestamp.from(from), java.sql.Timestamp.from(to));
    }

    private static RunView view(ReconciliationRun r, List<ReconciliationItem> items) {
        return new RunView(r.getId(), r.getSettlementDate(), r.getFileName(), r.getTotalRecords(),
                r.getMatchedCount(), r.getMismatchedCount(), r.getStatus(), r.getCreatedAt(),
                items.stream().map(i -> new ItemView(i.getBankReference(), i.getPaymentId(), i.getBankAmount(),
                        i.getLedgerAmount(), i.getResult())).toList());
    }
}
