package com.payrail.ledger;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, UUID> {

    List<LedgerEntry> findByTransactionId(UUID transactionId);

    /** Recomputes a balance from scratch. Used to prove the cached balance is correct. */
    @Query("""
            select coalesce(sum(case when e.direction = com.payrail.ledger.Direction.DEBIT
                                     then e.amount else -e.amount end), 0)
            from LedgerEntry e where e.accountId = :accountId
            """)
    long netDebits(UUID accountId);

    /** Over the whole ledger, total debits minus total credits must be exactly 0. */
    @Query("""
            select coalesce(sum(case when e.direction = com.payrail.ledger.Direction.DEBIT
                                     then e.amount else -e.amount end), 0)
            from LedgerEntry e
            """)
    long globalImbalance();
}
