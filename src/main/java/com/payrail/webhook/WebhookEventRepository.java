package com.payrail.webhook;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.NativeQuery;

public interface WebhookEventRepository extends JpaRepository<WebhookEvent, UUID> {

    /**
     * FOR UPDATE SKIP LOCKED lets several app instances run the dispatcher at the
     * same time without sending the same event twice: each one skips rows that
     * another instance has already locked.
     */
    @NativeQuery("""
            SELECT * FROM webhook_events
            WHERE status = 'PENDING' AND next_attempt_at <= now()
            ORDER BY next_attempt_at
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """)
    List<WebhookEvent> lockDueEvents(int limit);

    Page<WebhookEvent> findByMerchantIdOrderByCreatedAtDesc(UUID merchantId, Pageable pageable);

    Optional<WebhookEvent> findFirstByStatusOrderByNextAttemptAt(WebhookEvent.Status status);

    Optional<WebhookEvent> findByIdAndMerchantId(UUID id, UUID merchantId);
}
