# Learn step 2: the core backend

Step 2 adds auth, payments, the ledger, idempotency and refunds. There are 36 tests, and all of them pass.

## Try it by hand

Start the app with `.\mvnw.cmd spring-boot:run`, then run these in PowerShell:

```powershell
# 1. Sign up. Copy apiKey from the response, because it is shown only once.
$r = Invoke-RestMethod -Method Post http://localhost:8080/api/v1/auth/signup -ContentType 'application/json' `
     -Body '{"name":"Chai Shop","email":"chai@example.com","password":"secret123"}'
$h = @{ Authorization = "Bearer $($r.apiKey)" }

# 2. Create a ₹499 payment (amount is in paise)
$p = Invoke-RestMethod -Method Post http://localhost:8080/api/v1/payments -Headers ($h + @{'Idempotency-Key'='order-1'}) `
     -ContentType 'application/json' -Body '{"amount":49900,"description":"2 chai"}'

# 3. Pay it the way the checkout page will
Invoke-RestMethod -Method Post "http://localhost:8080/api/v1/checkout/$($p.id)/pay" -ContentType 'application/json' `
     -Body '{"method":"CARD","cardNumber":"4111111111111111"}'

# 4. Check the merchant balance: 49900 - 2% fee = 48902
Invoke-RestMethod http://localhost:8080/api/v1/ledger/balance -Headers $h
```

Test cards: a number ending in `0002` is declined, and one ending in `9995` fails with insufficient funds. A UPI ID starting with `fail` is rejected.

## Where things live

| Package | What it does |
|---------|--------------|
| `auth/` | Signup and login, API keys, a hand-written JWT, and `AuthInterceptor`, which checks credentials on every request |
| `merchant/` | The `Merchant` entity and its repository |
| `payment/` | The `Payment` entity and state machine, `PaymentService`, `MockBank`, and checkout endpoints |
| `refund/` | Refunds |
| `ledger/` | The double-entry ledger: accounts, transactions, entries, and `LedgerService.post()` |
| `idempotency/` | `IdempotencyService`, which makes "create" endpoints safe to retry |

## The five ideas to be able to explain in an interview

### 1. Authentication: two kinds of credentials (`auth/`)
- **API key** (`sk_test_...`) is for the merchant's *server*. We store only its SHA-256 hash and a short prefix for lookup, like a password. `ApiKeys.matches` uses a constant-time compare, so response timing gives nothing away.
- **JWT** is for the *dashboard* in a browser. Read `JwtService`: it is about 60 lines, and you can see the header, payload and HMAC signature being built.
- **Passwords** use BCrypt, which is deliberately slow, so stolen hashes are hard to crack.
- Login returns the same error for "no such email" and "wrong password", so attackers can't use it to find out which emails are registered.

### 2. Payment state machine (`PaymentStatus`)
`canMoveTo()` lists every legal transition, and `Payment.moveTo()` enforces it. That's why "pay twice" and "refund a failed payment" return 409. No `if` statements scattered around the code can forget a case.

### 3. Double-entry ledger (`LedgerService.post`)
- Every money movement is a `LedgerTransaction` with at least 2 entries, and the debits must equal the credits (`validate()`).
- Successful ₹1000 payment: DEBIT `PLATFORM_BANK` 1000 / CREDIT `MERCHANT_PAYABLE` 980 / CREDIT `PLATFORM_FEES` 20.
- Refund ₹1000: DEBIT `MERCHANT_PAYABLE` 1000 / CREDIT `PLATFORM_BANK` 1000. The merchant ends at -20 because the fee isn't returned.
- `Propagation.MANDATORY` means the ledger can only be written inside the caller's transaction, so a payment status change and its ledger entries commit or roll back together.
- `lockAll()` runs `SELECT ... FOR UPDATE ORDER BY id`. Locking in a fixed order prevents deadlocks when two postings touch the same accounts.
- The `cachedBalancesMatchBalancesRecomputedFromEntries` test proves that every cached balance equals the sum of its entries.

### 4. Idempotency (`IdempotencyService`)
Read the class comment first. The key trick is `INSERT ... ON CONFLICT DO NOTHING` on the `(merchant_id, idem_key)` primary key, which lets the **database** decide which of several concurrent retries wins. `concurrentRetriesCreateExactlyOnePayment` fires 10 requests at once and checks that exactly 1 payment exists afterwards.

### 5. Concurrency on a single payment
`PaymentRepository.lockById` takes a row lock (`PESSIMISTIC_WRITE`), so two "Pay" clicks, or two refunds on the same payment, are processed one after the other. The `@Version` column adds optimistic locking as a second safety net.

## Questions to test yourself
1. Why does `IdempotencyService` use `REQUIRES_NEW` for the claim instead of joining the outer transaction?
2. What would go wrong if `LedgerService.post` locked accounts in the order they appear in the postings list?
3. `PaymentService.pay` holds a DB lock while calling the bank. Why is that fine with a mock bank, and what would a real gateway do instead?
4. Why is the merchant balance -20 after a full refund? Is that a bug?
