package com.payrail.reconciliation;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface ReconciliationRunRepository extends JpaRepository<ReconciliationRun, UUID> {

    List<ReconciliationRun> findTop20ByMerchantIdOrderByCreatedAtDesc(UUID merchantId);

    Optional<ReconciliationRun> findByIdAndMerchantId(UUID id, UUID merchantId);
}

interface ReconciliationItemRepository extends JpaRepository<ReconciliationItem, UUID> {

    List<ReconciliationItem> findByRunIdOrderByResultAscBankReferenceAsc(UUID runId);
}
