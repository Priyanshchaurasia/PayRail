package com.payrail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.payrail.ledger.AccountType;
import com.payrail.ledger.Direction;
import com.payrail.ledger.LedgerAccount;
import com.payrail.ledger.LedgerTestAccess;
import com.payrail.ledger.Posting;
import com.payrail.payment.PaymentStatus;

/** Plain unit tests: no Spring, no database, run in milliseconds. */
class LedgerRulesTest {

    @Test
    void assetsGrowWithDebitsLiabilitiesWithCredits() {
        assertThat(AccountType.ASSET.signedAmount(Direction.DEBIT, 100)).isEqualTo(100);
        assertThat(AccountType.ASSET.signedAmount(Direction.CREDIT, 100)).isEqualTo(-100);
        assertThat(AccountType.LIABILITY.signedAmount(Direction.CREDIT, 100)).isEqualTo(100);
        assertThat(AccountType.REVENUE.signedAmount(Direction.DEBIT, 100)).isEqualTo(-100);
    }

    @Test
    void unbalancedPostingsAreRejected() {
        UUID merchant = UUID.randomUUID();
        assertThatThrownBy(() -> validate(List.of(
                Posting.debit(LedgerAccount.PLATFORM_BANK, 1000),
                Posting.credit(merchant, 999))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unbalanced");
    }

    @Test
    void singleEntryAndNonPositiveAmountsAreRejected() {
        assertThatThrownBy(() -> validate(List.of(Posting.debit(LedgerAccount.PLATFORM_BANK, 1000))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> validate(List.of(
                Posting.debit(LedgerAccount.PLATFORM_BANK, 0),
                Posting.credit(LedgerAccount.PLATFORM_FEES, 0))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void paymentStateMachineOnlyAllowsLegalMoves() {
        assertThat(PaymentStatus.CREATED.canMoveTo(PaymentStatus.PROCESSING)).isTrue();
        assertThat(PaymentStatus.CREATED.canMoveTo(PaymentStatus.SUCCEEDED)).isFalse();
        assertThat(PaymentStatus.FAILED.canMoveTo(PaymentStatus.REFUNDED)).isFalse();
        assertThat(PaymentStatus.REFUNDED.canMoveTo(PaymentStatus.PARTIALLY_REFUNDED)).isFalse();
    }

    private static void validate(List<Posting> postings) {
        LedgerTestAccess.validate(postings);
    }
}
