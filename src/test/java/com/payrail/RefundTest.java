package com.payrail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.payrail.support.IntegrationTest;

class RefundTest extends IntegrationTest {

    @Test
    void partialThenFullRefund() throws Exception {
        TestMerchant m = signup("shop@example.com");
        UUID paymentId = createPaymentId(m, 100_000);
        payWithCard(paymentId, GOOD_CARD);

        refund(m, paymentId, 30_000L)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amount").value(30_000))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
        mvc.perform(get("/api/v1/payments/" + paymentId).header("Authorization", "Bearer " + m.apiKey()))
                .andExpect(jsonPath("$.status").value("PARTIALLY_REFUNDED"))
                .andExpect(jsonPath("$.refundedAmount").value(30_000));

        refund(m, paymentId, null) // no amount = refund the rest (70_000)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amount").value(70_000));
        mvc.perform(get("/api/v1/payments/" + paymentId).header("Authorization", "Bearer " + m.apiKey()))
                .andExpect(jsonPath("$.status").value("REFUNDED"));

        // Bank: +1000 -1000 = 0. Merchant: +980 -1000 = -20 (fee is kept). Fees: 20.
        assertThat(balanceOf("PLATFORM_BANK")).isZero();
        assertThat(merchantBalance(m)).isEqualTo(-2_000);
        assertThat(balanceOf("PLATFORM_FEES")).isEqualTo(2_000);

        mvc.perform(get("/api/v1/payments/" + paymentId + "/refunds").header("Authorization", "Bearer " + m.apiKey()))
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void cannotRefundMoreThanWasPaid() throws Exception {
        TestMerchant m = signup("shop@example.com");
        UUID paymentId = createPaymentId(m, 10_000);
        payWithCard(paymentId, GOOD_CARD);

        refund(m, paymentId, 10_001L)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("REFUND_EXCEEDS_PAYMENT"));
        assertThat(merchantBalance(m)).isEqualTo(9_800);
    }

    @Test
    void cannotRefundAFailedOrUnpaidPayment() throws Exception {
        TestMerchant m = signup("shop@example.com");
        UUID unpaid = createPaymentId(m, 10_000);
        UUID failed = createPaymentId(m, 10_000);
        payWithCard(failed, DECLINED_CARD);

        refund(m, unpaid, null).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOT_REFUNDABLE"));
        refund(m, failed, null).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOT_REFUNDABLE"));
    }

    @Test
    void cachedBalancesMatchBalancesRecomputedFromEntries() throws Exception {
        TestMerchant m = signup("shop@example.com");
        for (long amount : new long[] {10_000, 25_050, 99_999}) {
            UUID id = createPaymentId(m, amount);
            payWithCard(id, GOOD_CARD);
            refund(m, id, 1_000L);
        }
        // For every account, the cached balance must equal what the entries say.
        Integer mismatches = jdbc.queryForObject("""
                SELECT count(*) FROM ledger_accounts a
                WHERE a.balance <> (
                    SELECT coalesce(sum(CASE
                        WHEN (e.direction = 'DEBIT') = (a.type IN ('ASSET','EXPENSE')) THEN e.amount
                        ELSE -e.amount END), 0)
                    FROM ledger_entries e WHERE e.account_id = a.id)
                """, Integer.class);
        assertThat(mismatches).isZero();
    }
}
