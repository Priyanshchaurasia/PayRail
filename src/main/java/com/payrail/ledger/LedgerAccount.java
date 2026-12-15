package com.payrail.ledger;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** A bucket of money. The balance is a cache of SUM(entries), kept up to date on every posting. */
@Entity
@Table(name = "ledger_accounts")
public class LedgerAccount {

    public static final UUID PLATFORM_BANK = UUID.fromString("00000000-0000-0000-0000-000000000001");
    public static final UUID PLATFORM_FEES = UUID.fromString("00000000-0000-0000-0000-000000000002");

    @Id
    private UUID id;

    @Column(nullable = false, unique = true)
    private String code;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AccountType type;

    @Column(name = "merchant_id")
    private UUID merchantId;

    @JdbcTypeCode(SqlTypes.CHAR) // the column is CHAR(3), e.g. "INR"
    @Column(nullable = false, length = 3)
    private String currency = "INR";

    @Column(nullable = false)
    private long balance;

    @Version
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected LedgerAccount() {
    }

    public LedgerAccount(String code, AccountType type, UUID merchantId) {
        this.id = UUID.randomUUID();
        this.code = code;
        this.type = type;
        this.merchantId = merchantId;
    }

    void apply(Direction direction, long amount) {
        this.balance += type.signedAmount(direction, amount);
    }

    public UUID getId() { return id; }
    public String getCode() { return code; }
    public AccountType getType() { return type; }
    public UUID getMerchantId() { return merchantId; }
    public String getCurrency() { return currency; }
    public long getBalance() { return balance; }
}
