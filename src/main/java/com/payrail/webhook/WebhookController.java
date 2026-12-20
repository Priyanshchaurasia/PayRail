package com.payrail.webhook;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.payrail.auth.AuthInterceptor;
import com.payrail.common.ApiException;

@RestController
@RequestMapping("/api/v1/webhooks/events")
public class WebhookController {

    public record EventView(UUID id, String type, WebhookEvent.Status status, int attempts, String lastError,
                            Instant createdAt, Instant nextAttemptAt, Instant deliveredAt, String payload) {

        static EventView of(WebhookEvent e) {
            return new EventView(e.getId(), e.getEventType(), e.getStatus(), e.getAttempts(), e.getLastError(),
                    e.getCreatedAt(), e.getNextAttemptAt(), e.getDeliveredAt(), e.getPayload());
        }
    }

    private final WebhookEventRepository events;
    private final ApplicationEventPublisher spring;

    public WebhookController(WebhookEventRepository events, ApplicationEventPublisher spring) {
        this.events = events;
        this.spring = spring;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<EventView> list(@RequestAttribute(AuthInterceptor.MERCHANT_ID) UUID merchantId,
                                @RequestParam(defaultValue = "0") int page) {
        Page<WebhookEvent> result = events.findByMerchantIdOrderByCreatedAtDesc(merchantId,
                PageRequest.of(Math.max(page, 0), 20));
        return result.getContent().stream().map(EventView::of).toList();
    }

    /** Send a FAILED (or still pending) event again right away. */
    @PostMapping("/{id}/retry")
    @Transactional
    public EventView retry(@RequestAttribute(AuthInterceptor.MERCHANT_ID) UUID merchantId, @PathVariable UUID id) {
        WebhookEvent event = events.findByIdAndMerchantId(id, merchantId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "EVENT_NOT_FOUND", "No such event"));
        if (event.getStatus() == WebhookEvent.Status.DELIVERED) {
            throw new ApiException(HttpStatus.CONFLICT, "ALREADY_DELIVERED", "Event was already delivered");
        }
        event.requeue();
        spring.publishEvent(new WebhookQueued());
        return EventView.of(event);
    }
}
