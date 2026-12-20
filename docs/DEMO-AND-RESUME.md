# Demo script, resume bullets and interview pitch

## 2-minute demo video (cut the webhooks or reconciliation step if you run long) (record with OBS or the Xbox Game Bar: Win + Alt + R)

| Time | Show | Say |
|------|------|-----|
| 0:00 | README on GitHub | "PayRail is a mini payment gateway I built to solve two real problems: duplicate charges on retries, and money that doesn't reconcile with the bank." |
| 0:15 | Sign up on the live site, then the API key card | "Merchants get a secret API key. It's shown once because only its hash is stored." |
| 0:30 | Overview → create a ₹499 payment → checkout → pay with 4111… | "The merchant's server creates a payment with an idempotency key, and the customer pays on the hosted checkout." |
| 0:50 | Create another and pay with …0002 | "Declines go through the same state machine." |
| 1:00 | Overview balance | "The balance comes from a double-entry ledger: ₹499 in, a 2% fee to the platform, the rest owed to the merchant." |
| 1:10 | Payments → **Inspect** on that payment | "Inspect shows every record this one click created: the bank it went to, and ledger lines where debits equal credits." |
| 1:15 | Refund ₹100 | "Partial refunds post their own balanced ledger entries." |
| 1:20 | Load test tab → Run (600 payments), then Smart routing tab → **Simulate outage** on the busiest bank | "Real gateways have several banks behind them. PayRail routes each payment to the bank with the best recent success rate. Watch: I take this bank down mid-load, the circuit breaker trips, and traffic moves to the others within seconds." |
| 1:35 | Load test results | "And this is the proof: 600 payments with hundreds of duplicate retries and double clicks, and every money invariant holds: one payment per key, nothing captured twice, ledger balanced." |
| 1:45 | Webhooks tab (webhook.site open beside it) | "Every event is written to an outbox in the same transaction and delivered with an HMAC signature and exponential-backoff retries." |
| 1:50 | Reconciliation → sample file → Reconcile | "Every day we compare the bank's settlement file with our captures. Here it caught a ₹1 short settlement, a payment the bank never settled, and money we have no record of." |
| 2:05 | Terminal: tests passing | "60 tests run against real Postgres in CI, including 10 concurrent retries that must produce exactly one payment." |

## Resume bullets (pick 3–4)

- Built **PayRail**, a payment gateway in **Java 21 / Spring Boot 4 / PostgreSQL** with a **double-entry ledger**, keeping every balance provably equal to the sum of its immutable entries
- Prevented duplicate charges with **idempotency keys** enforced by a DB primary key (`INSERT … ON CONFLICT`), verified by a test that fires **10 concurrent retries and gets exactly 1 payment**
- Built **at-least-once webhooks** with a **transactional outbox**, **HMAC-SHA256 signatures**, exponential backoff and `FOR UPDATE SKIP LOCKED` for multi-instance safety
- Built **success-rate based routing** across 3 acquirers with explore/exploit, automatic **failover** and a **circuit breaker**; a simulated bank outage shifts traffic to healthy banks within seconds
- Wrote a **load-testing harness** on Java 21 virtual threads that fires 600 payments with concurrent duplicate retries and checks 7 money invariants; it **caught a real JPA stale-entity race in the ledger**, which I fixed
- Automated **settlement reconciliation** that detects amount mismatches and payments missing on either side of the bank file
- Delivered a hosted checkout and merchant dashboard in vanilla JS, **60 tests** on GitHub Actions, containerized with Docker and deployed on Render + Neon

## 30-second pitch

> "I built a mini payment gateway, like a small Razorpay. What makes it interesting is the correctness work. Every rupee moves through a double-entry ledger, so money can't appear or disappear. Create calls are idempotent, so a retry after a timeout never charges twice, and I proved that with a concurrency test. Webhooks use the outbox pattern so they're never lost or sent for rolled-back payments. Payments are routed across three banks by live success rate, with failover and a circuit breaker, and there's a load test in the dashboard that hammers it with duplicate requests and then proves every rupee is accounted for. It even caught a real concurrency bug that I then fixed. And a reconciliation job compares our books with the bank's settlement file every day. It's Spring Boot and Postgres, tested against a real database in CI and deployed with Docker."

## Questions interviewers will ask, and where the answer is

| Question | Read |
|----------|------|
| Why integers for money? | LEARN-01 §2 |
| How do you stop double charges when 2 retries arrive at the same millisecond? | LEARN-02 §4 |
| How do you avoid deadlocks in the ledger? | LEARN-02 §3 (lock ordering) |
| Optimistic vs. pessimistic locking: which did you use, and where? | LEARN-02 §5 |
| What if the app crashes after charging but before sending the webhook? | LEARN-03, Webhooks (outbox) |
| Exactly-once vs. at-least-once delivery? | LEARN-03, Webhooks |
| How does your routing decide which bank? Why explore? | LEARN-04 §3 |
| What's a circuit breaker and why does it help? | LEARN-04 §4 |
| Tell me about a bug you found. | LEARN-04 §7 (the stale-entity race) |
| Is failing over on a timeout always safe? | LEARN-04 §8 (the card may already be charged) |
| What would you change for production scale? | See below |

### "What would you do next / at scale?"
- Call the bank **outside** the DB transaction: mark the payment PROCESSING, commit, call the bank, then update, with a recovery job for payments stuck in PROCESSING
- Move webhooks to a message queue (Kafka or SQS) once volume grows, and partition the ledger by merchant
- Encrypt webhook secrets at rest, rotate API keys, add per-key rate limiting
- Add tracing and metrics (Micrometer, Prometheus), and alerts on reconciliation mismatches
- Expire old idempotency keys (for example after 24 hours) with a cleanup job
