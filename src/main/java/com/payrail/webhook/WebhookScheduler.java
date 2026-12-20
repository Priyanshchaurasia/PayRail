package com.payrail.webhook;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import jakarta.annotation.PreDestroy;

/**
 * Decides WHEN to run the dispatcher, without polling the database:
 *  - right after a transaction that queued a webhook commits,
 *  - when the earliest retry is due (kept as one in-memory timer),
 *  - at startup and every few hours, to pick up anything a crash left behind.
 *
 * With nothing to send it runs no queries at all, so a serverless Postgres such as
 * Neon can suspend while the app stays up. The outbox table is still the source of
 * truth: losing the timer only delays an event, it never loses one.
 *
 * Turned off in tests (most call dispatchDue() directly).
 */
@Component
@ConditionalOnProperty(name = "payrail.webhooks.scheduler-enabled", havingValue = "true", matchIfMissing = true)
public class WebhookScheduler {

    private static final Logger log = LoggerFactory.getLogger(WebhookScheduler.class);

    /** Stops a busy loop if a due row is locked by another instance, or the DB clock is slightly behind ours. */
    private static final Duration MIN_WAIT = Duration.ofSeconds(1);
    private static final Duration WAIT_AFTER_ERROR = Duration.ofMinutes(1);

    private final WebhookDispatcher dispatcher;
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("webhooks").daemon().factory());

    private ScheduledFuture<?> timer;
    private Instant timerAt;

    public WebhookScheduler(WebhookDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onQueued(WebhookQueued event) {
        wakeAt(Instant.now());
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        wakeAt(Instant.now());
    }

    @Scheduled(initialDelayString = "${payrail.webhooks.sweep-interval:PT6H}",
            fixedDelayString = "${payrail.webhooks.sweep-interval:PT6H}")
    public void sweep() {
        wakeAt(Instant.now());
    }

    /** Keeps a single timer: an earlier time replaces it, a later one is ignored. */
    private synchronized void wakeAt(Instant when) {
        if (executor.isShutdown() || (timer != null && !when.isBefore(timerAt))) {
            return;
        }
        if (timer != null) {
            timer.cancel(false);
        }
        timerAt = when;
        long delayMs = Math.max(0, Duration.between(Instant.now(), when).toMillis());
        timer = executor.schedule(this::run, delayMs, TimeUnit.MILLISECONDS);
    }

    private synchronized void clearTimer() {
        timer = null;
    }

    private void run() {
        // Cleared first, so an event committed while we are sending sets a new timer.
        clearTimer();
        try {
            while (dispatcher.dispatchDue() > 0) {
                // keep going until the backlog is empty
            }
            dispatcher.nextDueAt().ifPresent(due -> {
                Instant earliest = Instant.now().plus(MIN_WAIT);
                wakeAt(due.isBefore(earliest) ? earliest : due);
            });
        } catch (RuntimeException e) {
            log.warn("Webhook dispatch failed, trying again in {}", WAIT_AFTER_ERROR, e);
            wakeAt(Instant.now().plus(WAIT_AFTER_ERROR));
        }
    }

    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }
}
