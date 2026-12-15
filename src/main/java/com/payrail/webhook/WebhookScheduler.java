package com.payrail.webhook;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Runs the dispatcher every 2 seconds. Turned off in tests (they call dispatchDue() directly). */
@Component
@ConditionalOnProperty(name = "payrail.webhooks.scheduler-enabled", havingValue = "true", matchIfMissing = true)
public class WebhookScheduler {

    private final WebhookDispatcher dispatcher;

    public WebhookScheduler(WebhookDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @Scheduled(fixedDelayString = "${payrail.webhooks.poll-interval:PT2S}")
    public void run() {
        dispatcher.dispatchDue();
    }
}
