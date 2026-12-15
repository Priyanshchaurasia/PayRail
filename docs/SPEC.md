# PayRail: specification

PayRail is a small payment gateway in the style of Razorpay, Stripe or Juspay.
Merchants integrate with its API to accept payments. Behind that API sits a
double-entry ledger, so every rupee can be accounted for.

## 1. The problem

Online payments break in two common ways:

1. **Duplicate charges.** A network timeout makes the merchant's server retry
   "create payment", and the customer is charged twice.
2. **Money that doesn't add up.** The gateway's records say ₹10,000 was
   collected, but the bank settled ₹9,800. Nobody can tell which payments are
   missing or wrong until someone checks by hand.

PayRail solves both. **Idempotency keys** make retries safe, and an automated
**reconciliation** job compares the ledger with the bank's settlement file
every day.

## 2. Users

| Actor    | What they do |
|----------|--------------|
| Merchant | Signs up, gets an API key, creates payments and refunds, sees the dashboard, receives webhooks |
| Customer | Pays on PayRail's hosted checkout page (card / UPI / netbanking, simulated) |
| Operator | Uploads the bank settlement file and reviews reconciliation mismatches |

## 3. Features (scope for the 10 days)

**Must have**
- Merchant signup and login (JWT for the dashboard, secret API key for server-to-server calls)
- Create a payment with an `Idempotency-Key` header, and get or list payments
- Hosted checkout page that runs the payment through a **mock bank**, which succeeds or fails based on test card numbers
- Payment status flow: `CREATED → PROCESSING → SUCCEEDED | FAILED`
- Full and partial refunds: `SUCCEEDED → PARTIALLY_REFUNDED → REFUNDED`
- Double-entry ledger posting for captures, fees and refunds, plus a balance endpoint
- Webhooks signed with HMAC-SHA256, retried with exponential backoff
- Reconciliation: upload a settlement CSV, then match it against the ledger and report mismatches
- Merchant dashboard: payments list, balances, refunds, reconciliation results

**Nice to have (only if time allows)**
- Rate limiting per API key
- Swagger / OpenAPI docs page
- Simple fraud rule (block more than N failed attempts per card in 10 minutes)

## 4. Architecture

```
 Browser (HTML/CSS/JS)            Merchant's server
   │  dashboard (JWT)                │  API key + Idempotency-Key
   ▼                                 ▼
 ┌──────────────────── Spring Boot (one deployable) ────────────────────┐
 │  merchant ─ payment ─ refund ─ ledger ─ webhook ─ reconciliation      │
 │                          │                 │                          │
 │                      MockBank       @Scheduled retry job              │
 └──────────────────────────┬────────────────────────────────────────────┘
                            ▼
                      PostgreSQL (Flyway migrations)
```

It is a single Spring Boot app (a "modular monolith"), split into packages by
feature. The frontend is static files served by the same app, which keeps
deployment to one service plus one database.

## 5. Data model

Defined in `src/main/resources/db/migration/V1__init_schema.sql`.

| Table | Purpose |
|-------|---------|
| `merchants` | Merchant account, hashed password, hashed API key, webhook URL and secret, fee rate |
| `payments` | One payment: amount, status, method, fee, refunded amount, bank reference |
| `refunds` | Refunds against a payment |
| `ledger_accounts` | Money buckets: `PLATFORM_BANK` (asset), `PLATFORM_FEES` (revenue), `MERCHANT_PAYABLE:<id>` (liability) |
| `ledger_transactions` | One business event, unique per (reference_type, reference_id), so it is never posted twice |
| `ledger_entries` | Debit and credit lines. For each transaction, debits = credits |
| `idempotency_keys` | Stored response per (merchant, key) |
| `webhook_events` | Outbox of events to deliver, with attempts and the next retry time |
| `reconciliation_runs` / `_items` | Result of each settlement-file check |

**Money rule:** amounts are `BIGINT` in paise. ₹499.00 is stored as `49900`.

### Ledger postings

| Event | Debit | Credit |
|-------|-------|--------|
| Payment of ₹1000 succeeds, 2% fee | PLATFORM_BANK 1000 | MERCHANT_PAYABLE 980, PLATFORM_FEES 20 |
| Refund of ₹500 | MERCHANT_PAYABLE 500 | PLATFORM_BANK 500 |

## 6. API (v1)

Merchant server APIs use `Authorization: Bearer <secret API key>`. Dashboard APIs use a JWT.

| Method | Path | Notes |
|--------|------|-------|
| POST | `/api/v1/auth/signup` | returns the API key **once** |
| POST | `/api/v1/auth/login` | returns a JWT |
| POST | `/api/v1/payments` | needs `Idempotency-Key` |
| GET  | `/api/v1/payments/{id}` | |
| GET  | `/api/v1/payments/{id}/refunds` | |
| GET  | `/api/v1/payments/{id}/trace` | every record the payment created: bank attempts, ledger entries, refunds, webhooks |
| GET  | `/api/v1/checkout/{paymentId}` | public: what the checkout page shows |
| GET  | `/api/v1/payments?status=&page=` | |
| POST | `/api/v1/payments/{id}/refunds` | needs `Idempotency-Key` |
| POST | `/api/v1/checkout/{paymentId}/pay` | called by the checkout page; routed across acquirers |
| GET  | `/api/v1/ledger/balance` | merchant's payable balance |
| GET  | `/api/v1/merchant/me` | profile, key prefix, webhook settings |
| PUT  | `/api/v1/merchant/webhook` | set the webhook URL |
| GET  | `/api/v1/webhooks/events` | recent webhook deliveries |
| POST | `/api/v1/webhooks/events/{id}/retry` | resend now |
| POST | `/api/v1/reconciliation/runs?date=` | upload a settlement CSV (multipart `file`) |
| GET  | `/api/v1/reconciliation/runs` | recent runs |
| GET  | `/api/v1/reconciliation/sample-settlement?date=` | demo CSV with deliberate problems |
| GET  | `/api/v1/reconciliation/runs/{id}` | summary and mismatches |
| GET  | `/api/v1/routing/acquirers` | each bank's settings, observed success rate, circuit state |
| PUT  | `/api/v1/routing/acquirers/{name}` | `{enabled, successRate}`: simulate an outage or a flaky bank |
| POST | `/api/v1/routing/reset` | restore default bank settings and forget health history |
| GET  | `/api/v1/routing/timeline?minutes=&bucketSeconds=` | attempts per bank over time (for the chart) |
| POST | `/api/v1/simulations` | start a load test (202 Accepted) |
| GET  | `/api/v1/simulations/{id}` | progress and invariant check results |
| GET  | `/api/v1/ping` | health check |

Every error uses the same JSON shape: `{"code","message","fields","timestamp"}`.

## 7. Key design decisions (good interview talking points)

- **Integers for money.** Floating point can't represent 0.1 exactly.
- **Double-entry ledger.** Balances are derived from immutable entries, and the cached `balance` column can always be rebuilt and checked.
- **Idempotency.** The `(merchant_id, key)` primary key means two concurrent retries can't both insert, and the second gets the stored response.
- **Optimistic locking (`version`).** Two refunds racing on the same payment can't both succeed.
- **Transactional outbox for webhooks.** The event row is written in the same DB transaction as the payment update, so we never tell the merchant something we didn't save.
- **Flyway.** The schema is versioned in Git, and Hibernate only validates it.

## 8. Plan

| Days | Step |
|------|------|
| 1–2  | Spec, schema, Spring Boot skeleton ✅ |
| 3–6  | Auth, payments, ledger, idempotency, refunds, tests ✅ |
| 7–8  | Checkout page, dashboard, webhooks, reconciliation ✅ |
| 9–10 | Docker image, CI, deploy (Render + Neon), README with diagram, demo video |
