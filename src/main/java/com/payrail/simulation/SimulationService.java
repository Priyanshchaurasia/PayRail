package com.payrail.simulation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.payrail.common.ApiException;
import com.payrail.idempotency.IdempotencyService;
import com.payrail.payment.PaymentDtos.CheckoutView;
import com.payrail.payment.PaymentDtos.CreatePaymentRequest;
import com.payrail.payment.PaymentDtos.PayRequest;
import com.payrail.payment.PaymentService;
import com.payrail.payment.PaymentStatus;
import com.payrail.refund.RefundDtos.CreateRefundRequest;
import com.payrail.refund.RefundService;
import com.payrail.simulation.SimulationJob.Check;
import com.payrail.simulation.SimulationJob.Settings;

import tools.jackson.databind.ObjectMapper;

/**
 * The "prove it" load test. Fires many payments through the REAL services, on many
 * threads at once, and deliberately misbehaves like real clients do:
 *
 *  - retries "create payment" with the SAME Idempotency-Key, concurrently (network timeouts)
 *  - double-clicks "Pay" (two concurrent pay calls for one payment)
 *  - retries refunds with the same key
 *
 * Then it checks the invariants a payments company cares about most, straight from the database:
 * exactly one payment per key, no payment captured twice, ledger balanced to the paisa, cached
 * balances equal to recomputed ones, no over-refunds, merchant balance equal to what it should be.
 */
@Service
public class SimulationService {

    private static final Logger log = LoggerFactory.getLogger(SimulationService.class);
    private static final String GOOD_CARD = "4111111111111111";
    private static final String DECLINED_CARD = "4000000000000002";

    private final IdempotencyService idempotency;
    private final PaymentService payments;
    private final RefundService refunds;
    private final ObjectMapper json;
    private final JdbcTemplate jdbc;
    private final Map<UUID, SimulationJob> jobs = new ConcurrentHashMap<>();
    /** Virtual threads (Java 21): cheap enough to start one per request. */
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public SimulationService(IdempotencyService idempotency, PaymentService payments, RefundService refunds,
                             ObjectMapper json, JdbcTemplate jdbc) {
        this.idempotency = idempotency;
        this.payments = payments;
        this.refunds = refunds;
        this.json = json;
        this.jdbc = jdbc;
    }

    public SimulationJob.SimulationView start(UUID merchantId, Settings settings) {
        boolean busy = jobs.values().stream()
                .anyMatch(j -> j.merchantId.equals(merchantId) && j.status == SimulationJob.Status.RUNNING);
        if (busy) {
            throw new ApiException(HttpStatus.CONFLICT, "SIMULATION_RUNNING", "A load test is already running");
        }
        SimulationJob job = new SimulationJob(merchantId, settings);
        jobs.put(job.id, job);
        executor.submit(() -> run(job));
        return job.view();
    }

    public SimulationJob.SimulationView get(UUID merchantId, UUID jobId) {
        SimulationJob job = jobs.get(jobId);
        if (job == null || !job.merchantId.equals(merchantId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "SIMULATION_NOT_FOUND", "No such load test");
        }
        return job.view();
    }

    private void run(SimulationJob job) {
        try {
            Semaphore slots = new Semaphore(job.settings.concurrency());
            List<Future<?>> all = new ArrayList<>();
            for (int i = 0; i < job.settings.payments(); i++) {
                int n = i;
                slots.acquireUninterruptibly();
                all.add(executor.submit(() -> {
                    try {
                        onePayment(job, n);
                    } catch (Exception e) {
                        job.unexpectedErrors.incrementAndGet();
                        log.warn("Simulated payment {} failed unexpectedly", n, e);
                    } finally {
                        job.completed.incrementAndGet();
                        slots.release();
                    }
                }));
            }
            for (Future<?> f : all) {
                f.get();
            }
            job.checks = verify(job);
            job.status = SimulationJob.Status.COMPLETED;
        } catch (Exception e) {
            log.error("Load test failed", e);
            job.error = e.getMessage();
            job.status = SimulationJob.Status.FAILED;
        } finally {
            job.finishedAt = java.time.Instant.now();
        }
    }

    private void onePayment(SimulationJob job, int n) throws Exception {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        boolean misbehave = rnd.nextDouble() < job.settings.duplicateRate();
        int copies = misbehave ? 3 : 1;
        UUID merchantId = job.merchantId;

        // 1. Create, possibly 3 concurrent copies with the same Idempotency-Key.
        String key = job.tag() + "-" + n;
        CreatePaymentRequest create = new CreatePaymentRequest(rnd.nextLong(100, 500_000), "INR",
                job.tag() + " #" + n, null);
        List<String> ids = concurrently(job, copies, () -> idempotentCall(job, () -> idempotency.execute(
                merchantId, key, "POST /payments", create,
                () -> new IdempotencyService.Outcome(HttpStatus.CREATED, payments.create(merchantId, create)))));
        UUID paymentId = UUID.fromString(json.readTree(ids.getFirst()).get("id").asString());

        // 2. Pay, possibly double-clicked.
        boolean decline = rnd.nextDouble() < job.settings.declineRate();
        PayRequest pay = new PayRequest("CARD", decline ? DECLINED_CARD : GOOD_CARD, null, null);
        long started = System.nanoTime();
        List<CheckoutView> results = concurrently(job, copies, () -> {
            try {
                return payments.pay(paymentId, pay);
            } catch (ApiException e) {
                job.duplicatesAbsorbed.incrementAndGet(); // INVALID_STATE: second click safely rejected
                return null;
            }
        });
        job.payLatenciesMs.add((System.nanoTime() - started) / 1_000_000);
        CheckoutView outcome = results.stream().filter(java.util.Objects::nonNull).findFirst().orElseThrow();

        String acquirer = jdbc.queryForObject("SELECT acquirer FROM payments WHERE id = ?", String.class, paymentId);
        if (acquirer != null) {
            job.byAcquirer.computeIfAbsent(acquirer, k -> new AtomicInteger()).incrementAndGet();
        }
        if (outcome.status() != PaymentStatus.SUCCEEDED) {
            if ("All acquirers unavailable, please try again".equals(outcome.failureReason())) {
                job.technicalFailures.incrementAndGet();
            } else {
                job.declined.incrementAndGet();
            }
            return;
        }
        job.approved.incrementAndGet();

        // 3. Sometimes refund half, retrying with the same key.
        if (rnd.nextDouble() < job.settings.refundRate()) {
            String refundKey = key + "-refund";
            CreateRefundRequest refund = new CreateRefundRequest(Math.max(1, create.amount() / 2), "Load test refund");
            concurrently(job, misbehave ? 2 : 1, () -> idempotentCall(job, () -> idempotency.execute(merchantId,
                    refundKey, "POST /payments/" + paymentId + "/refunds", refund,
                    () -> new IdempotencyService.Outcome(HttpStatus.CREATED,
                            refunds.create(merchantId, paymentId, refund)))));
            job.refunds.incrementAndGet();
        }
    }

    /** A well-behaved client: on 409 "still in progress" it waits a moment and retries the same key. */
    private String idempotentCall(SimulationJob job, Supplier<ResponseEntity<String>> call) {
        for (int attempt = 0; ; attempt++) {
            try {
                ResponseEntity<String> response = call.get();
                if ("true".equals(response.getHeaders().getFirst("Idempotent-Replayed"))) {
                    job.duplicatesAbsorbed.incrementAndGet();
                }
                return response.getBody();
            } catch (ApiException e) {
                if (e.getStatus() != HttpStatus.CONFLICT || attempt > 50) {
                    throw e;
                }
                sleep(20); // counted once, when the retry is answered with the stored response
            }
        }
    }

    /** Runs the same call `copies` times at the same moment and returns every result. */
    private <T> List<T> concurrently(SimulationJob job, int copies, java.util.concurrent.Callable<T> call)
            throws Exception {
        job.requestsSent.addAndGet(copies);
        job.duplicateRequests.addAndGet(copies - 1);
        if (copies == 1) {
            return java.util.Collections.singletonList(call.call());
        }
        List<Future<T>> futures = new ArrayList<>();
        for (int i = 0; i < copies; i++) {
            futures.add(executor.submit(call));
        }
        List<T> out = new ArrayList<>();
        for (Future<T> f : futures) {
            out.add(f.get());
        }
        return out;
    }

    private List<Check> verify(SimulationJob job) {
        List<Check> checks = new ArrayList<>();
        int expected = job.settings.payments();

        checks.add(new Check("No request crashed with an unexpected error", "0",
                String.valueOf(job.unexpectedErrors.get()), job.unexpectedErrors.get() == 0));

        Integer created = jdbc.queryForObject(
                "SELECT count(*) FROM payments WHERE merchant_id = ? AND description LIKE ?",
                Integer.class, job.merchantId, job.tag() + " #%");
        checks.add(new Check("Exactly one payment per Idempotency-Key", String.valueOf(expected),
                String.valueOf(created), created != null && created == expected));

        Integer doubleCaptured = jdbc.queryForObject("""
                SELECT count(*) FROM (SELECT reference_id FROM ledger_transactions
                WHERE reference_type = 'PAYMENT' GROUP BY reference_id HAVING count(*) > 1) d
                """, Integer.class);
        checks.add(new Check("No payment captured twice", "0", String.valueOf(doubleCaptured), doubleCaptured == 0));

        Long imbalance = jdbc.queryForObject("""
                SELECT coalesce(sum(CASE WHEN direction = 'DEBIT' THEN amount ELSE -amount END), 0)
                FROM ledger_entries
                """, Long.class);
        checks.add(new Check("Ledger balanced: total debits = total credits", "0 paise", imbalance + " paise",
                imbalance == 0));

        Integer mismatched = jdbc.queryForObject("""
                SELECT count(*) FROM ledger_accounts a
                WHERE a.balance <> (SELECT coalesce(sum(CASE
                        WHEN (e.direction = 'DEBIT') = (a.type IN ('ASSET','EXPENSE')) THEN e.amount
                        ELSE -e.amount END), 0)
                    FROM ledger_entries e WHERE e.account_id = a.id)
                """, Integer.class);
        checks.add(new Check("Every cached balance equals the sum of its entries", "0 accounts off",
                mismatched + " accounts off", mismatched == 0));

        Integer overRefunded = jdbc.queryForObject(
                "SELECT count(*) FROM payments WHERE merchant_id = ? AND refunded_amount > amount",
                Integer.class, job.merchantId);
        checks.add(new Check("No payment refunded more than it was paid", "0", String.valueOf(overRefunded),
                overRefunded == 0));

        Map<String, Object> money = jdbc.queryForMap("""
                SELECT
                  (SELECT coalesce(sum(amount - fee_amount), 0) FROM payments
                    WHERE merchant_id = ? AND status IN ('SUCCEEDED','PARTIALLY_REFUNDED','REFUNDED')) -
                  (SELECT coalesce(sum(r.amount), 0) FROM refunds r JOIN payments p ON p.id = r.payment_id
                    WHERE p.merchant_id = ?) AS expected,
                  (SELECT balance FROM ledger_accounts WHERE code = ?) AS actual
                """, job.merchantId, job.merchantId, "MERCHANT_PAYABLE:" + job.merchantId);
        long expectedBalance = ((Number) money.get("expected")).longValue();
        long actualBalance = ((Number) money.get("actual")).longValue();
        checks.add(new Check("Merchant balance = captures - fees - refunds", expectedBalance + " paise",
                actualBalance + " paise", expectedBalance == actualBalance));
        return checks;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
