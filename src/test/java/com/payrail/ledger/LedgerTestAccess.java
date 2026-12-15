package com.payrail.ledger;

import java.util.List;

/** Lives in the same package as LedgerService so tests can call its package-private validate(). */
public final class LedgerTestAccess {

    private LedgerTestAccess() {
    }

    public static void validate(List<Posting> postings) {
        LedgerService.validate(postings);
    }
}
