package com.payrail.ledger;

import java.util.UUID;

/** One line of a ledger transaction before it is saved: "DEBIT account X by 1000". */
public record Posting(UUID accountId, Direction direction, long amount) {

    public static Posting debit(UUID accountId, long amount) {
        return new Posting(accountId, Direction.DEBIT, amount);
    }

    public static Posting credit(UUID accountId, long amount) {
        return new Posting(accountId, Direction.CREDIT, amount);
    }
}
