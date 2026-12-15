package com.payrail.merchant;

import java.net.URI;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.payrail.auth.AuthInterceptor;
import com.payrail.common.ApiException;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/api/v1/merchant")
public class MerchantController {

    public record MerchantView(UUID id, String name, String email, String apiKeyPrefix, String webhookUrl,
                               String webhookSecret, int feeBps) {

        static MerchantView of(Merchant m) {
            return new MerchantView(m.getId(), m.getName(), m.getEmail(), m.getApiKeyPrefix(), m.getWebhookUrl(),
                    m.getWebhookSecret(), m.getFeeBps());
        }
    }

    /** url = null or "" removes the webhook. */
    public record WebhookRequest(@Size(max = 500) String url) {
    }

    private final MerchantRepository merchants;

    public MerchantController(MerchantRepository merchants) {
        this.merchants = merchants;
    }

    @GetMapping("/me")
    @Transactional(readOnly = true)
    public MerchantView me(@RequestAttribute(AuthInterceptor.MERCHANT_ID) UUID merchantId) {
        return MerchantView.of(load(merchantId));
    }

    @PutMapping("/webhook")
    @Transactional
    public MerchantView setWebhook(@RequestAttribute(AuthInterceptor.MERCHANT_ID) UUID merchantId,
                                   @Valid @RequestBody WebhookRequest req) {
        Merchant merchant = load(merchantId);
        String url = req.url() == null || req.url().isBlank() ? null : req.url().trim();
        if (url != null) {
            validateUrl(url);
        }
        merchant.setWebhookUrl(url);
        return MerchantView.of(merchant);
    }

    private static void validateUrl(String url) {
        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme();
            if (uri.getHost() == null || !("http".equals(scheme) || "https".equals(scheme))) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_URL", "Webhook URL must be a valid http(s) URL");
        }
    }

    private Merchant load(UUID merchantId) {
        return merchants.findById(merchantId).orElseThrow(
                () -> new ApiException(HttpStatus.NOT_FOUND, "MERCHANT_NOT_FOUND", "Merchant not found"));
    }
}
