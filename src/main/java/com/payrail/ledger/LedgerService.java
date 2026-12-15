package com.payrail.ledger;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.payrail.common.ApiException;

/**
 * The only class allowed to move money. Every posting:
 *  1. must balance (sum of debits == sum of credits),
 *  2. is recorded at most once per business event (reference type + id),
 *  3. locks the affected accounts, writes immutable entries and updates cached balances
 *     in the same database transaction as the caller (payment, refund...).
 */
@Service
public class LedgerService {

    public static final String REF_PAYMENT = "PAYMENT";
    public static final String REF_REFUND = "REFUND";

    private final LedgerAccountRepository accounts;
    private final LedgerTransactionRepository transactions;
    private final LedgerEntryRepository entries;

    public LedgerService(LedgerAccountRepository accounts, LedgerTransactionRepository transactions,
                         LedgerEntryRepository entries) {
        this.accounts = accounts;
        this.transactions = transactions;
        this.entries = entries;
    }

    public static String merchantAccountCode(UUID merchantId) {
        return "MERCHANT_PAYABLE:" + merchantId;
    }

    /** Money PayRail owes the merchant: a LIABILITY from PayRail's point of view. */
    @Transactional(propagation = Propagation.MANDATORY)
    public LedgerAccount openMerchantAccount(UUID merchantId) {
        return accounts.save(new LedgerAccount(merchantAccountCode(merchantId), AccountType.LIABILITY, merchantId));
    }

    @Transactional(readOnly = true)
    public LedgerAccount merchantAccount(UUID merchantId) {
        return accounts.findByCode(merchantAccountCode(merchantId))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND",
                        "Merchant ledger account not found"));
    }

    /**
     * Returns just the id of the merchant's account, for building postings.
     *
     * Why not merchantAccount(id).getId()? That loads the account entity, unlocked,
     * into this transaction. post() then re-reads it with SELECT ... FOR UPDATE; if
     * another transaction updated the balance in between, Hibernate holds two
     * different versions of the same row and throws. The load test found this bug
     * under concurrent payments; the single-threaded tests never could.
     */
    @Transactional(readOnly = true)
    public UUID merchantAccountId(UUID merchantId) {
        return accounts.findIdByCode(merchantAccountCode(merchantId))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND",
                        "Merchant ledger account not found"));
    }

    /**
     * MANDATORY = must be called inside an existing transaction, so the ledger
     * write commits or rolls back together with the payment/refund change.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public LedgerTransaction post(String referenceType, UUID referenceId, String description,
                                  List<Posting> postings) {
        validate(postings);
        if (transactions.existsByReferenceTypeAndReferenceId(referenceType, referenceId)) {
            // The DB unique constraint is the real guarantee; this gives a clearer error first.
            throw new ApiException(HttpStatus.CONFLICT, "ALREADY_POSTED",
                    referenceType + " " + referenceId + " is already in the ledger");
        }

        Map<UUID, LedgerAccount> locked = new HashMap<>();
        accounts.lockAll(postings.stream().map(Posting::accountId).distinct().toList())
                .forEach(a -> locked.put(a.getId(), a));

        LedgerTransaction txn = transactions.save(new LedgerTransaction(referenceType, referenceId, description));
        for (Posting p : postings) {
            LedgerAccount account = locked.get(p.accountId());
            if (account == null) {
                throw new IllegalStateException("Unknown ledger account " + p.accountId());
            }
            account.apply(p.direction(), p.amount());
            entries.save(new LedgerEntry(txn.getId(), account.getId(), p.direction(), p.amount()));
        }
        return txn;
    }

    static void validate(List<Posting> postings) {
        if (postings.size() < 2) {
            throw new IllegalArgumentException("A ledger transaction needs at least two entries");
        }
        long debits = 0;
        long credits = 0;
        for (Posting p : postings) {
            if (p.amount() <= 0) {
                throw new IllegalArgumentException("Posting amounts must be positive");
            }
            if (p.direction() == Direction.DEBIT) {
                debits = Math.addExact(debits, p.amount());
            } else {
                credits = Math.addExact(credits, p.amount());
            }
        }
        if (debits != credits) {
            throw new IllegalArgumentException(
                    "Unbalanced ledger transaction: debits=" + debits + " credits=" + credits);
        }
    }
}
