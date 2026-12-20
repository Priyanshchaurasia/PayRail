# Learn step 1: the foundations

Read the files in this order. Each part says what to look at and why it's built that way.

## 1. `pom.xml`: the build file
Maven reads this to download libraries and build the app.
- `spring-boot-starter-parent` 4.1.3 pins compatible versions of everything.
- `starter-webmvc`: REST controllers and an embedded Tomcat server.
- `starter-data-jpa`: Hibernate/JPA for mapping Java classes to tables (used from step 2).
- `starter-flyway` + `flyway-database-postgresql`: runs the SQL migrations on startup.
- `starter-validation`: `@NotNull`, `@Positive` and similar checks on request bodies.
- `starter-actuator`: `/actuator/health`, which checks the app and its database. (The hosting platform calls the lighter `/api/v1/ping` instead, so its constant checks don't keep the database awake.)

`mvnw` / `mvnw.cmd` is the **Maven wrapper**. It downloads the right Maven version itself, so you don't need to install Maven.

## 2. `V1__init_schema.sql`: the database
This is the most important file in step 1. Things to understand:
- **Why BIGINT paise and not DECIMAL or DOUBLE?** Doubles round (0.1 + 0.2 = 0.30000000000000004). Integers in the smallest unit are exact and fast. Stripe and Razorpay APIs both take amounts in the smallest unit.
- **CHECK constraints** (`amount > 0`, `refunded_amount <= amount`) make the database itself reject bad data, even if there's a bug in the Java code.
- **The ledger tables.** One `ledger_transaction` holds two or more `ledger_entries`. Debits must equal credits. Look at the postings table in `SPEC.md` section 5 and make sure it makes sense to you. This is the question JPMorgan and Goldman interviewers like most.
- **`UNIQUE (reference_type, reference_id)`** on ledger transactions means the same payment can never be posted to the ledger twice.
- **`idempotency_keys` primary key `(merchant_id, idem_key)`.** If two identical requests arrive at the same moment, only one INSERT can win. The database enforces this, not Java.
- **`version` columns** are for optimistic locking. Hibernate adds `WHERE version = ?` to updates, and if someone else changed the row first, the update fails instead of silently overwriting it.
- **`webhook_events`** is an *outbox*. We save the event in the same transaction as the payment, and a background job sends it later and retries on failure.

## 3. `application.yml`: configuration
- `${DB_URL:jdbc:...}` means "use the environment variable DB_URL if it's set, otherwise use this default". That's how the same jar runs locally and in the cloud.
- `ddl-auto: validate` means Hibernate never changes the schema, only Flyway does. That's what real teams do.
- `open-in-view: false` stops lazy-loading database queries from happening while the web response is being written, which is a common performance trap.

## 4. `common/`: shared building blocks
- `ApiError`: one JSON error shape for the whole API.
- `ApiException`: services throw this with a status and code, such as `404 PAYMENT_NOT_FOUND`.
- `GlobalExceptionHandler` (`@RestControllerAdvice`): catches exceptions from all controllers and turns them into `ApiError`. Unknown errors become a generic 500, so stack traces never leak.
- `PingController`: the simplest possible endpoint, for checking the app is up.

## 5. Tests
- `PingControllerTest` uses **MockMvc** to call the endpoint without a real HTTP server.
- `SchemaMigrationTest` boots the whole app against `payrail_test` and checks that Flyway created all 10 tables and the 2 system ledger accounts.

## Questions to test yourself
1. Why is `ledger_accounts.balance` described as a "cache"? How would you check it's correct?
2. What happens if the merchant sends the same `Idempotency-Key` with a *different* amount? (Hint: `request_hash`.)
3. Why does a successful payment *credit* `MERCHANT_PAYABLE`? Whose money is it?
