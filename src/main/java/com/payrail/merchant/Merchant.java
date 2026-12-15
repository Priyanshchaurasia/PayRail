package com.payrail.merchant;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A business that accepts payments through PayRail. Maps to the merchants table. */
@Entity
@Table(name = "merchants")
public class Merchant {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false, unique = true)
    private String email;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Column(name = "api_key_prefix", nullable = false, unique = true)
    private String apiKeyPrefix;

    @Column(name = "api_key_hash", nullable = false)
    private String apiKeyHash;

    @Column(name = "webhook_url")
    private String webhookUrl;

    @Column(name = "webhook_secret", nullable = false)
    private String webhookSecret;

    @Column(name = "fee_bps", nullable = false)
    private int feeBps = 200;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected Merchant() {
        // for JPA
    }

    public Merchant(String name, String email, String passwordHash, String apiKeyPrefix,
                    String apiKeyHash, String webhookSecret) {
        this.id = UUID.randomUUID();
        this.name = name;
        this.email = email;
        this.passwordHash = passwordHash;
        this.apiKeyPrefix = apiKeyPrefix;
        this.apiKeyHash = apiKeyHash;
        this.webhookSecret = webhookSecret;
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public String getEmail() { return email; }
    public String getPasswordHash() { return passwordHash; }
    public String getApiKeyPrefix() { return apiKeyPrefix; }
    public String getApiKeyHash() { return apiKeyHash; }
    public String getWebhookUrl() { return webhookUrl; }
    public String getWebhookSecret() { return webhookSecret; }
    public int getFeeBps() { return feeBps; }
    public Instant getCreatedAt() { return createdAt; }

    public void setWebhookUrl(String webhookUrl) { this.webhookUrl = webhookUrl; }
}
