package com.payrail.ledger;

/**
 * Accounting "normal balance" rules:
 *  - ASSET and EXPENSE accounts grow with DEBITS   (e.g. money sitting in our bank)
 *  - LIABILITY and REVENUE accounts grow with CREDITS (e.g. money we owe merchants, fees we earned)
 */
public enum AccountType {
    ASSET(true), LIABILITY(false), REVENUE(false), EXPENSE(true);

    private final boolean debitNormal;

    AccountType(boolean debitNormal) {
        this.debitNormal = debitNormal;
    }

    /** How much this entry changes the account's balance (+ or -). */
    public long signedAmount(Direction direction, long amount) {
        boolean increases = (direction == Direction.DEBIT) == debitNormal;
        return increases ? amount : -amount;
    }
}
