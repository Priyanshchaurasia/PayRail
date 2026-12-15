package com.payrail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import com.payrail.support.IntegrationTest;

class PaymentFlowTest extends IntegrationTest {

    @Test
    void createdPaymentStartsInCreatedState() throws Exception {
        TestMerchant m = signup("shop@example.com");
        createPayment(m, 100_000, "order-1")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CREATED"))
                .andExpect(jsonPath("$.amount").value(100_000))
                .andExpect(jsonPath("$.currency").value("INR"));
    }

    @Test
    void amountMustBePositive() throws Exception {
        TestMerchant m = signup("shop@example.com");
        createPayment(m, 0, "order-1")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.amount").exists());
    }

    @Test
    void idempotencyKeyHeaderIsRequired() throws Exception {
        TestMerchant m = signup("shop@example.com");
        mvc.perform(post("/api/v1/payments").header("Authorization", "Bearer " + m.apiKey())
                        .contentType(MediaType.APPLICATION_JSON).content(toJson(Map.of("amount", 100))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MISSING_HEADER"));
    }

    @Test
    void successfulPaymentPostsBalancedLedgerEntries() throws Exception {
        TestMerchant m = signup("shop@example.com");
        UUID paymentId = createPaymentId(m, 100_000); // ₹1000.00

        payWithCard(paymentId, GOOD_CARD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));

        // 2% fee: PayRail's bank +1000, merchant is owed 980, PayRail earned 20
        assertThat(balanceOf("PLATFORM_BANK")).isEqualTo(100_000);
        assertThat(merchantBalance(m)).isEqualTo(98_000);
        assertThat(balanceOf("PLATFORM_FEES")).isEqualTo(2_000);

        mvc.perform(get("/api/v1/payments/" + paymentId).header("Authorization", "Bearer " + m.apiKey()))
                .andExpect(jsonPath("$.feeAmount").value(2_000))
                .andExpect(jsonPath("$.bankReference").isNotEmpty())
                .andExpect(jsonPath("$.method").value("CARD"));

        assertLedgerIsBalanced();
    }

    @Test
    void declinedPaymentFailsAndMovesNoMoney() throws Exception {
        TestMerchant m = signup("shop@example.com");
        UUID paymentId = createPaymentId(m, 50_000);

        payWithCard(paymentId, DECLINED_CARD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.failureReason").value("Card declined"));

        assertThat(merchantBalance(m)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger_entries", Integer.class)).isZero();
    }

    @Test
    void paymentCannotBePaidTwice() throws Exception {
        TestMerchant m = signup("shop@example.com");
        UUID paymentId = createPaymentId(m, 50_000);
        payWithCard(paymentId, GOOD_CARD).andExpect(status().isOk());

        payWithCard(paymentId, GOOD_CARD)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE"));
        assertThat(merchantBalance(m)).isEqualTo(49_000);
    }

    @Test
    void merchantsCannotSeeEachOthersPayments() throws Exception {
        TestMerchant alice = signup("alice@example.com");
        TestMerchant bob = signup("bob@example.com");
        UUID alicePayment = createPaymentId(alice, 10_000);

        mvc.perform(get("/api/v1/payments/" + alicePayment).header("Authorization", "Bearer " + bob.apiKey()))
                .andExpect(status().isNotFound());
        refund(bob, alicePayment, null).andExpect(status().isNotFound());
    }

    @Test
    void listFiltersByStatus() throws Exception {
        TestMerchant m = signup("shop@example.com");
        UUID paid = createPaymentId(m, 10_000);
        createPaymentId(m, 20_000);
        payWithCard(paid, GOOD_CARD);

        mvc.perform(get("/api/v1/payments?status=SUCCEEDED").header("Authorization", "Bearer " + m.apiKey()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].id").value(paid.toString()));
        mvc.perform(get("/api/v1/payments").header("Authorization", "Bearer " + m.apiKey()))
                .andExpect(jsonPath("$.totalItems").value(2));
    }

    @Test
    void checkoutViewIsPublicAndHidesFees() throws Exception {
        TestMerchant m = signup("shop@example.com");
        UUID paymentId = createPaymentId(m, 10_000);
        mvc.perform(get("/api/v1/checkout/" + paymentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.merchantName").value("Test Store"))
                .andExpect(jsonPath("$.amount").value(10_000))
                .andExpect(jsonPath("$.feeAmount").doesNotExist());
    }

    private void assertLedgerIsBalanced() {
        Long imbalance = jdbc.queryForObject("""
                SELECT coalesce(sum(CASE WHEN direction = 'DEBIT' THEN amount ELSE -amount END), 0)
                FROM ledger_entries
                """, Long.class);
        assertThat(imbalance).isZero();
    }
}
