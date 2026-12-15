# LEARN-04: Smart routing and the load test

This note walks through the two "wow" features: routing payments across several banks, and the load test that proves the money stays correct under pressure. Read it with the code open.

## 1. The problem routing solves

A gateway like Razorpay or Juspay doesn't have one bank behind it. It has several **acquirers** (the banks that actually process card payments). Each one has a different success rate, speed and cost, and each one has bad days. If you always send traffic to one acquirer and it goes down, every payment fails. Routing is the gateway's answer: pick the best acquirer for each payment, and switch away from a bad one quickly.

PayRail has three simulated acquirers (`routing/AcquirerRegistry.java`):

| Bank | Real success rate | Latency | Personality |
|------|-------------------|---------|-------------|
| ALPHA | 97% | ~90 ms | Reliable but slower |
| BETA | 92% | ~45 ms | Fast, mostly reliable |
| GAMMA | 80% | ~25 ms | Fastest, least reliable |

The router does **not** read these numbers. It only sees what actually happens, just like a real gateway, which doesn't know a bank's true reliability either.

## 2. How a payment is routed (`RoutingService.route`)

1. `Router.rank()` returns the banks in the order to try them.
2. Try the first bank. If it **answers** (approved *or* declined), stop. A decline is the bank working correctly: the card is bad, and trying another bank would be wrong.
3. If it has a **technical error** (timeout, outage), record it and fail over to the next bank. At most 3 tries.
4. Every attempt is saved in `payment_attempts` and reported to `HealthTracker`, so the next payment learns from this one.

All of this happens inside the payment's transaction (`Propagation.MANDATORY`), so the attempts and the payment's final state commit together.

## 3. How the router ranks banks (`Router.java`)

**Exploit:** sort by recent success rate, best first; on a tie, the faster bank wins.

**Explore:** 10% of the time, put a random healthy bank first. Without this, a bank that had a bad minute would never get traffic again, so we'd never notice it had recovered. This is the classic explore/exploit trade-off (a "multi-armed bandit").

**Circuit breaker:** banks whose circuit is OPEN go to the very end, used only if everything else fails.

## 4. Measuring health (`HealthTracker.java`)

- **Sliding window** of the last 50 outcomes per bank. Old history drops out, so the router reacts to *now*, not last week.
- **Laplace smoothing:** success rate = (successes + 1) / (attempts + 2). A bank with no data starts at 50%, not 0% or 100%, so one lucky request can't make it look perfect.
- **Circuit breaker:** 3 technical failures in a row opens the circuit for 20 seconds (CLOSED → OPEN). After the cool-down it becomes HALF_OPEN and gets traffic again; the first successful answer closes it. This stops us hammering a bank that is clearly down, which also helps it recover.

The state is in memory with a `synchronized` block per bank. Interview note: with several app instances, each instance learns on its own. At scale you'd share the counters (for example in Redis) or accept per-instance learning, which many real systems do.

## 5. What to show in the demo

Dashboard → **Smart routing**. Start a load test, switch back, then click **Simulate outage** on the bank getting the most traffic. In the live chart you'll see a short red spike (timeouts), the circuit open, and traffic move to the other banks within a couple of seconds. Bring the bank back online and it slowly wins traffic back through exploration.

You can also drag a bank's **Real reliability** slider down to, say, 50% and watch the router learn to avoid it, without being told.

## 6. The load test (`simulation/SimulationService.java`)

Dashboard → **Load test** runs hundreds of payments through the real services, on Java 21 **virtual threads**, with a semaphore limiting how many run in parallel. It deliberately behaves like a buggy client:

- sends "create payment" 3 times **at the same moment** with the same `Idempotency-Key`
- double-clicks **Pay**
- sends refunds twice with the same key
- uses declined cards for some payments

When everything is done it checks the database (`verify()`):

| Check | Why it matters |
|-------|----------------|
| No request crashed with an unexpected error | Concurrency bugs often show up as random 500s |
| Exactly one payment per Idempotency-Key | No duplicate charges |
| No payment captured twice | Double-click safety |
| Ledger balanced: total debits = total credits | Money can't appear or vanish |
| Every cached balance equals the sum of its entries | The fast balance column never drifts |
| No payment refunded more than it was paid | Refund race safety |
| Merchant balance = captures − fees − refunds | The books add up end to end |

A smaller version runs in the test suite (`SimulationTest`) with GAMMA forced to 50% reliability, so failover happens during the test.

## 7. The real bug the load test found (great interview story)

The first time the load test ran, a few requests failed with:

> `ObjectOptimisticLockingFailureException: conflicting version of entity already held in persistence context` (LedgerAccount)

**What was happening:** to post a capture, the code first loaded the merchant's ledger account normally (`merchantAccount(id)`, no lock) just to get its id. Then `lockAll()` loaded the same row again with `SELECT … FOR UPDATE`. Under load, another transaction updated that account's balance between the two reads. Hibernate's persistence context already held the *old* copy, with the old `@Version`, so the locked read clashed with it.

**The fix:** `LedgerService.merchantAccountId()` reads only the id with a small query (`select a.id from LedgerAccount a where a.code = :code`), so the entity is loaded exactly once, under the lock.

**The lesson:** in JPA, "read the entity, then lock it" is a trap. Lock on the *first* read. The single-request tests could never catch this. It needed real concurrency, which is exactly why the load test exists.

## 8. What you'd do in production

- Route on more than success rate: cost per bank, card network and issuer bank, payment method, amount
- Share health stats across instances (Redis) and alert when a circuit opens
- Call the bank outside the DB transaction (see LEARN-02's "what next")
- Retry only when it is safe: a timeout may still have charged the card, so a real gateway asks the first bank for the payment's status before failing over
