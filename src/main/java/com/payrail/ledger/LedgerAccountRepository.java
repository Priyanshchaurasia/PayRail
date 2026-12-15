package com.payrail.ledger;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface LedgerAccountRepository extends JpaRepository<LedgerAccount, UUID> {

    Optional<LedgerAccount> findByCode(String code);

    /** Only the id: loading the whole entity here would put a stale copy in the persistence context. */
    @Query("select a.id from LedgerAccount a where a.code = :code")
    Optional<UUID> findIdByCode(String code);

    /**
     * SELECT ... FOR UPDATE: other transactions that want to post to these accounts
     * wait until we commit. Ordering by id means two postings always lock accounts
     * in the same order, which prevents deadlocks.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from LedgerAccount a where a.id in :ids order by a.id")
    List<LedgerAccount> lockAll(Collection<UUID> ids);
}
