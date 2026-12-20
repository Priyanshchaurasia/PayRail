# PayRail

**A mini payment gateway built with Spring Boot and PostgreSQL.** It has a double-entry ledger, idempotent payment APIs, **smart routing across three banks with automatic failover**, signed webhooks with retries, automated settlement reconciliation, and a built-in **load test** that proves no money is lost or duplicated under concurrent retries.

> Live demo: _add your Render URL here_ · Test card `4111 1111 1111 1111`

![Merchant dashboard](docs/screenshots/dashboard.png)

**See what every button does.** Press Inspect on a payment to see each step and the real database records behind it, including the balanced ledger entries:

![Inspect view showing one payment step by step](docs/screenshots/inspect.png)

<p><img src="docs/screenshots/routing.png" width="48%" alt="Smart routing during a bank outage"> <img src="docs/screenshots/loadtest.png" width="48%" alt="Load test results"></p>

<p><img src="docs/screenshots/checkout.png" width="48%" alt="Hosted checkout"> <img src="docs/screenshots/reconciliation.png" width="48%" alt="Reconciliation result"></p>

## Why this project

Payment systems fail in quiet, expensive ways. A timeout makes a merchant retry and the customer is **charged twice**. A lost callback means a payment marked *failed* actually succeeded. The bank settles **₹9,800 when the books say ₹10,000**. PayRail is a small gateway built around preventing and detecting exactly these problems:

| Problem | How PayRail handles it |
|---------|------------------------|
| Duplicate charges on retry | `Idempotency-Key` on every create call, enforced by a database primary key, so 10 concurrent retries still create exactly 1 payment |
| Money appearing or disappearing | **Double-entry ledger**: every movement is balanced debits and credits, and cached balances are provably equal to the sum of entries |
| Two requests changing the same payment | Row locks (`SELECT … FOR UPDATE`), a strict state machine, and optimistic locking (`@Version`) |
| Merchant not told about a payment | **Transactional outbox** for webhooks, with HMAC-SHA256 signatures and exponential-backoff retries |
| A bank goes down | **Smart routing** picks the bank with the best recent success rate, fails over on timeouts, and a **circuit breaker** skips a dead bank |
| "It works on my machine, with one user" | A built-in **load test** fires hundreds of concurrent, duplicated requests and checks 7 money invariants in the database |
| Our records vs. the bank's | **Reconciliation** of the daily settlement file, flagging amount mismatches and payments missing on either side |

## Features

- Merchant signup and login (BCrypt passwords, JWT for the dashboard, hashed secret API keys for servers)
- Payments API with a hosted checkout page (card, UPI and netbanking)
- Smart routing across 3 simulated acquirers: success-rate ranking with exploration, failover, circuit breaker, live traffic chart, and outage buttons for demos
- Load test from the dashboard on Java 21 virtual threads, with a pass/fail report of 7 invariants
- Full and partial refunds
- Real-time merchant balance from the ledger
- Signed webhooks: `payment.succeeded`, `payment.failed`, `refund.succeeded`
- Settlement reconciliation with a downloadable demo file
- Merchant dashboard in plain HTML, CSS and JavaScript
- **Inspect view**: a step-by-step timeline of everything one payment changed (bank attempts, status, ledger entries, refunds, webhooks), read from the real tables
- Built-in **Guide** tab: a tour that ticks itself off, plus what each button changes
- 60 integration and unit tests against real PostgreSQL, plus CI on GitHub Actions

## Architecture

```mermaid
flowchart LR
    subgraph Clients
        D[Merchant dashboard<br/>HTML/CSS/JS + JWT]
        C[Hosted checkout page]
        S[Merchant server<br/>API key + Idempotency-Key]
    end
    subgraph PayRail[Spring Boot app]
        A[Auth interceptor]
        P[Payments & refunds]
        I[Idempotency]
        L[Double-entry ledger]
        W[Webhook outbox<br/>+ dispatcher]
        R[Reconciliation]
        B[Mock bank]
    end
    DB[(PostgreSQL<br/>Flyway migrations)]
    M[Merchant webhook endpoint]
    F[Bank settlement CSV]

    D --> A
    S --> A
    C --> P
    A --> P
    P --> I
    P --> B
    P --> L
    P --> W
    W -- signed POST, retries --> M
    F --> R
    R --> DB
    L --> DB
    I --> DB
    W --> DB
```

### Ledger postings

| Event | Debit | Credit |
|-------|-------|--------|
| ₹1,000 payment succeeds (2% fee) | `PLATFORM_BANK` 1,000 | `MERCHANT_PAYABLE` 980 · `PLATFORM_FEES` 20 |
| ₹1,000 refund | `MERCHANT_PAYABLE` 1,000 | `PLATFORM_BANK` 1,000 |

All amounts are stored as integers in paise. There are no floating-point numbers anywhere near money.

## Tech stack

Java 21 · Spring Boot 4 (Web MVC, Data JPA, Validation, Actuator) · PostgreSQL 16 · Flyway · HTML/CSS/JS · Docker · GitHub Actions · Render + Neon

## Run locally

Prerequisites: Java 21+ and Docker Desktop.

```bash
docker compose up -d          # PostgreSQL on localhost:5432
./mvnw test                   # 60 tests  (Windows: .\mvnw.cmd test)
./mvnw spring-boot:run        # http://localhost:8080
```

Or run everything in containers: `docker build -t payrail .`

### Try the API

```bash
# Sign up (the response includes your secret API key, shown once)
curl -s -X POST localhost:8080/api/v1/auth/signup -H 'Content-Type: application/json' \
  -d '{"name":"Chai Shop","email":"chai@example.com","password":"secret123"}'

# Create a ₹499 payment (amount in paise). Retrying with the same key returns the same payment.
curl -s -X POST localhost:8080/api/v1/payments \
  -H "Authorization: Bearer $API_KEY" -H 'Idempotency-Key: order-1001' \
  -H 'Content-Type: application/json' -d '{"amount":49900,"description":"2 chai"}'
```

Then open the `checkoutUrl` from the response and pay with `4111 1111 1111 1111`. A card ending in `0002` is declined.

Full endpoint list: [docs/SPEC.md](docs/SPEC.md#6-api-v1).

## Deploy (Render + Neon, free)

1. Create a free Postgres database on [Neon](https://neon.tech) and note the host, database, user and password.
2. Push this repo to GitHub. On [Render](https://render.com), choose **New → Blueprint** and select the repo. It reads `render.yaml` and builds the `Dockerfile`.
3. Set the environment variables:
   - `DB_URL` = `jdbc:postgresql://<neon-host>/<db>?sslmode=require`
   - `DB_USER`, `DB_PASSWORD`
   - `JWT_SECRET` is generated for you
4. Flyway creates the schema on first start. Render checks `/api/v1/ping`, which doesn't touch the database.

PayRail runs no database queries while idle (webhooks are sent on commit and retries use an in-memory timer, not polling), so a serverless Postgres can suspend even though the app stays up.

## Project layout

```
src/main/java/com/payrail/
  auth/            signup, login, API keys, JWT, request authentication
  merchant/        merchant profile and webhook settings
  payment/         payments, state machine, checkout API
  routing/         acquirers, router, health tracking, circuit breaker, failover
  simulation/      load test with invariant checks
  refund/          full and partial refunds
  trace/           everything one payment changed, for the Inspect view
  ledger/          double-entry ledger
  idempotency/     safe retries with Idempotency-Key
  webhook/         outbox, signed delivery, retries with backoff
  reconciliation/  settlement file vs. captured payments
  common/          error handling, health check
src/main/resources/
  db/migration/    Flyway SQL migrations
  static/          login, dashboard, hosted checkout
docs/              design spec and code walkthroughs (LEARN-01 to LEARN-04)
```

## Design notes

See [docs/SPEC.md](docs/SPEC.md) for the full design and [docs/LEARN-02](docs/LEARN-02-core-backend.md) / [LEARN-03](docs/LEARN-03-webhooks-recon-ui.md) / [LEARN-04](docs/LEARN-04-routing-and-load-test.md) for walkthroughs of the key decisions: locking order in the ledger, why the idempotency claim runs in its own transaction, at-least-once webhook delivery, and more.
