# Learn step 3: webhooks, reconciliation and the UI

Step 3 adds outgoing webhooks, settlement reconciliation, and the three web pages. There are 46 tests now, all passing.

## Try the whole flow (about 5 minutes)

1. `docker compose up -d`, then `.\mvnw.cmd spring-boot:run`, then open http://localhost:8080
2. **Create account.** Copy the API key it shows you, because it is shown only once.
3. **Overview → Create & open checkout.** Pay with `4111 1111 1111 1111`. Create another payment and pay it with `4000 0000 0000 0002`, which is declined.
4. **Payments → Refund** a partial amount.
5. **Webhooks.** To see real deliveries, open https://webhook.site, copy your unique URL, paste it into the URL field, and click Save. Make another payment and watch the signed POST arrive there.
6. **Reconciliation → Download a sample file**, choose it in the file picker, and click **Reconcile**. With at least 3 successful payments that day, you'll see an amount mismatch, a payment missing at the bank, and an unknown bank reference.

## Webhooks (`webhook/`)

| Piece | Idea |
|-------|------|
| `WebhookPublisher.publish()` | **Transactional outbox.** The event row is inserted in the *same* DB transaction as the payment or refund, so we never announce something that rolled back, and never lose an event for something that committed. |
| `WebhookDispatcher.dispatchDue()` | Picks up due events with `FOR UPDATE SKIP LOCKED`. That lets two app instances share the work without sending the same event twice. |
| `WebhookScheduler` | Decides when to run the dispatcher: right after the transaction commits (`@TransactionalEventListener`), when the next retry is due (one in-memory timer), and at startup plus every 6 hours as a safety net. It used to poll every 2 seconds, which would have kept a serverless database awake all month. If the app crashes, the outbox row is still there and the startup run sends it. |
| `WebhookEvent.markAttemptFailed()` | **Exponential backoff**: retries after 10s, 20s, 40s and so on, capped at 1 hour, and gives up after 8 attempts. The dashboard's "Retry now" button requeues an event by hand. |
| `WebhookSigner` | Header `PayRail-Signature: t=<time>,v1=HMAC_SHA256(secret, "<time>.<body>")`. The merchant recomputes it to prove the request came from us and wasn't changed. The timestamp stops old requests from being replayed. |

Delivery is **at least once**, so a merchant can receive the same event twice, for example if their server times out after processing it. That's why every event has an `id` (also sent as the `PayRail-Event-Id` header), which merchants use to ignore duplicates. Stripe and Razorpay work the same way.

## Reconciliation (`reconciliation/`)

Every day the bank sends a settlement file listing the money it actually moved. `ReconciliationService.run()` compares it with the payments we captured that day, matched by `bank_reference`:

| Result | Meaning | Real-world cause |
|--------|---------|------------------|
| `MATCHED` | same reference, same amount | normal |
| `AMOUNT_MISMATCH` | same reference, different amount | bank deducted charges, currency rounding, a bug |
| `MISSING_IN_LEDGER` | bank settled it, we have no record | our callback was lost, so a "failed" payment actually succeeded |
| `MISSING_IN_BANK` | we captured it, bank didn't settle | settlement delayed to the next day, or the bank reversed it |

Finance and operations teams at Razorpay, Juspay and the big banks spend a lot of effort on exactly this. Being able to explain it is a strong talking point.

`V2__reconciliation_per_merchant.sql` shows how to change the schema safely: a **new** migration file. Never edit V1 after it has run anywhere.

## Frontend (`src/main/resources/static/`)

Plain HTML, CSS and JavaScript with no framework. The Spring Boot app serves it, so it deploys as part of the same app.

- `js/api.js`: one `fetch` wrapper that adds the JWT, turns API errors into readable messages, formats paise as ₹, and **escapes** every value before it goes into HTML (`esc()`), so a payment description like `<script>` can't run.
- `index.html` + `js/auth.js`: login and signup. The JWT is kept in `localStorage`.
- `checkout.html` + `js/checkout.js`: the customer-facing page, which uses only the public `/checkout` API.
- `dashboard.html` + `js/dashboard.js`: five tabs (Overview, Payments, Webhooks, Reconciliation, Developers). Refunds and test payments send a fresh `Idempotency-Key` from `crypto.randomUUID()`.
- `js/guide.js` (added later): the **Guide** tab, the "What just happened" card, and the **Inspect** drawer. The drawer reads `GET /api/v1/payments/{id}/trace` (`trace/PaymentTraceService`), which collects one payment's rows from every table in a single `REPEATABLE_READ` transaction, so a refund can never show up without its ledger entries. The public checkout page gets only the bank's name, never fees or ledger data.

## Questions to test yourself
1. Why not just send the webhook directly inside `PaymentService.pay()`? Give two things that could go wrong.
2. What does `SKIP LOCKED` give us that plain `FOR UPDATE` doesn't?
3. A payment shows as FAILED in PayRail but appears in the bank's settlement file. Which result does reconciliation report, and what should the operations team do?
4. Storing the JWT in `localStorage` is simple but exposed to XSS. What is the alternative, and what new problem does it bring? (Hint: cookies and CSRF.)
