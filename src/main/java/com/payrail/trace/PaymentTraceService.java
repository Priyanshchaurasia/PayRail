package com.payrail.trace;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.payrail.common.ApiException;
import com.payrail.ledger.Direction;
import com.payrail.payment.PaymentDtos.PaymentResponse;
import com.payrail.payment.PaymentRepository;

/**
 * Collects every row that one payment created or changed, across all the tables,
 * so the dashboard can answer "what did that button actually do?" with real data.
 * Read-only: it never changes anything.
 */
@Service
public class PaymentTraceService {

    public record Attempt(String acquirer, String outcome, String error, int latencyMs, Instant createdAt) {
    }

    public record Entry(String account, Direction direction, long amount) {
    }

    /** One balanced ledger transaction. referenceId is the payment id or the refund id. */
    public record LedgerPosting(UUID id, String referenceType, UUID referenceId, Instant createdAt,
                                List<Entry> entries, long totalDebits, long totalCredits) {
    }

    public record RefundTrace(UUID id, long amount, String status, String idempotencyKey, Instant createdAt) {
    }

    /** subjectId is the payment or refund the event is about. */
    public record WebhookTrace(UUID id, UUID subjectId, String type, String status, int attempts, String lastError,
                               Instant createdAt, Instant deliveredAt) {
    }

    public record PaymentTrace(PaymentResponse payment, String idempotencyKey, List<Attempt> attempts,
                               List<LedgerPosting> ledger, List<RefundTrace> refunds, List<WebhookTrace> webhooks) {
    }

    private final PaymentRepository payments;
    private final JdbcTemplate jdbc;

    public PaymentTraceService(PaymentRepository payments, JdbcTemplate jdbc) {
        this.payments = payments;
        this.jdbc = jdbc;
    }

    /**
     * REPEATABLE_READ gives all the queries below the same snapshot, so a refund that
     * commits halfway through can't show up without its ledger entries.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PaymentTrace trace(UUID merchantId, UUID paymentId) {
        PaymentResponse payment = payments.findByIdAndMerchantId(paymentId, merchantId)
                .map(PaymentResponse::of)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PAYMENT_NOT_FOUND",
                        "No payment with that id"));
        Map<String, String> keys = idempotencyKeys(merchantId, paymentId);
        return new PaymentTrace(payment, keys.get(paymentId.toString()), attempts(paymentId), ledger(paymentId),
                refunds(paymentId, keys), webhooks(merchantId, paymentId));
    }

    private List<Attempt> attempts(UUID paymentId) {
        return jdbc.query("""
                SELECT acquirer, outcome, error, latency_ms, created_at
                  FROM payment_attempts WHERE payment_id = ? ORDER BY created_at
                """, (rs, i) -> new Attempt(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4),
                        instant(rs, 5)), paymentId);
    }

    private List<LedgerPosting> ledger(UUID paymentId) {
        Map<UUID, LedgerPosting> postings = new LinkedHashMap<>();
        jdbc.query("""
                SELECT t.id, t.reference_type, t.reference_id, t.created_at, a.code, e.direction, e.amount
                  FROM ledger_transactions t
                  JOIN ledger_entries e ON e.transaction_id = t.id
                  JOIN ledger_accounts a ON a.id = e.account_id
                 WHERE (t.reference_type = 'PAYMENT' AND t.reference_id = ?)
                    OR (t.reference_type = 'REFUND'
                        AND t.reference_id IN (SELECT id FROM refunds WHERE payment_id = ?))
                 ORDER BY t.created_at, t.id, e.direction DESC, e.amount DESC
                """, (ResultSet rs) -> {
            UUID id = rs.getObject(1, UUID.class);
            Entry entry = new Entry(rs.getString(5), Direction.valueOf(rs.getString(6)), rs.getLong(7));
            LedgerPosting before = postings.get(id);
            List<Entry> entries = before == null ? new ArrayList<>() : before.entries();
            entries.add(entry);
            postings.put(id, new LedgerPosting(id, rs.getString(2), rs.getObject(3, UUID.class), instant(rs, 4),
                    entries, total(entries, Direction.DEBIT), total(entries, Direction.CREDIT)));
        }, paymentId, paymentId);
        return List.copyOf(postings.values());
    }

    private static long total(List<Entry> entries, Direction direction) {
        return entries.stream().filter(e -> e.direction() == direction).mapToLong(Entry::amount).sum();
    }

    private List<RefundTrace> refunds(UUID paymentId, Map<String, String> keys) {
        return jdbc.query("""
                SELECT id, amount, status, created_at FROM refunds WHERE payment_id = ? ORDER BY created_at
                """, (rs, i) -> new RefundTrace(rs.getObject(1, UUID.class), rs.getLong(2), rs.getString(3),
                        keys.get(rs.getString(1)), instant(rs, 4)), paymentId);
    }

    /** Refund events carry the refund's own id plus the paymentId it belongs to. */
    private List<WebhookTrace> webhooks(UUID merchantId, UUID paymentId) {
        return jdbc.query("""
                SELECT id, (payload->'data'->>'id')::uuid, event_type, status, attempts, last_error,
                       created_at, delivered_at
                  FROM webhook_events
                 WHERE merchant_id = ?
                   AND (payload->'data'->>'id' = ? OR payload->'data'->>'paymentId' = ?)
                 ORDER BY created_at
                """, (rs, i) -> new WebhookTrace(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getString(3), rs.getString(4), rs.getInt(5), rs.getString(6), instant(rs, 7),
                        instant(rs, 8)), merchantId, paymentId.toString(), paymentId.toString());
    }

    /** Created object id (payment or refund) -> the Idempotency-Key its request carried. */
    private Map<String, String> idempotencyKeys(UUID merchantId, UUID paymentId) {
        Map<String, String> keys = new HashMap<>();
        jdbc.query("""
                SELECT response_body::jsonb->>'id', idem_key
                  FROM idempotency_keys
                 WHERE merchant_id = ? AND status = 'COMPLETED'
                   AND (response_body::jsonb->>'id' = ? OR response_body::jsonb->>'paymentId' = ?)
                """, (ResultSet rs) -> {
            keys.put(rs.getString(1), rs.getString(2));
        }, merchantId, paymentId.toString(), paymentId.toString());
        return keys;
    }

    private static Instant instant(ResultSet rs, int column) throws SQLException {
        var timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }
}
