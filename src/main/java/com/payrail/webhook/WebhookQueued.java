package com.payrail.webhook;

/** Published inside a transaction that put a webhook in the outbox; WebhookScheduler reacts once it commits. */
public record WebhookQueued() {
}
