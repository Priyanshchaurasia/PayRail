package com.payrail;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import com.payrail.support.IntegrationTest;

class PaymentTraceTest extends IntegrationTest {

    private ResultActions trace(TestMerchant m, UUID paymentId) throws Exception {
        return mvc.perform(get("/api/v1/payments/" + paymentId + "/trace")
                .header("Authorization", "Bearer " + m.apiKey()));
    }

    @Test
    void aNewPaymentHasMovedNoMoney() throws Exception {
        TestMerchant m = signup("shop@example.com");
        UUID id = UUID.fromString(readJson(createPayment(m, 49_900, "order-1001").andReturn()).get("id").asString());

        trace(m, id).andExpect(status().isOk())
                .andExpect(jsonPath("$.payment.status").value("CREATED"))
                .andExpect(jsonPath("$.idempotencyKey").value("order-1001"))
                .andExpect(jsonPath("$.attempts", hasSize(0)))
                .andExpect(jsonPath("$.ledger", hasSize(0)))
                .andExpect(jsonPath("$.webhooks", hasSize(0)));
    }

    @Test
    void showsFailoverLedgerRefundAndWebhooks() throws Exception {
        TestMerchant m = signup("shop@example.com");
        // All banks are equally healthy, so the fastest (GAMMA) is tried first. Take it down.
        acquirers.find("GAMMA").orElseThrow().setEnabled(false);
        UUID id = createPaymentId(m, 49_900);
        payWithCard(id, GOOD_CARD).andExpect(jsonPath("$.acquirer").value("BETA"));
        String refundId = readJson(refund(m, id, 10_000L).andReturn()).get("id").asString();

        trace(m, id).andExpect(status().isOk())
                .andExpect(jsonPath("$.payment.status").value("PARTIALLY_REFUNDED"))
                .andExpect(jsonPath("$.attempts", hasSize(2)))
                .andExpect(jsonPath("$.attempts[0].outcome").value("TECHNICAL_ERROR"))
                .andExpect(jsonPath("$.attempts[1].outcome").value("APPROVED"))
                // capture: 499.00 in = 489.02 owed to the merchant + 9.98 fee
                .andExpect(jsonPath("$.ledger", hasSize(2)))
                .andExpect(jsonPath("$.ledger[0].referenceType").value("PAYMENT"))
                .andExpect(jsonPath("$.ledger[0].entries", hasSize(3)))
                .andExpect(jsonPath("$.ledger[0].entries[0].account").value("PLATFORM_BANK"))
                .andExpect(jsonPath("$.ledger[0].entries[1].amount").value(48_902))
                .andExpect(jsonPath("$.ledger[0].entries[2].amount").value(998))
                .andExpect(jsonPath("$.ledger[0].totalDebits").value(49_900))
                .andExpect(jsonPath("$.ledger[0].totalCredits").value(49_900))
                .andExpect(jsonPath("$.ledger[1].referenceId").value(refundId))
                .andExpect(jsonPath("$.ledger[1].totalDebits").value(10_000))
                .andExpect(jsonPath("$.refunds", hasSize(1)))
                .andExpect(jsonPath("$.refunds[0].idempotencyKey").isNotEmpty())
                .andExpect(jsonPath("$.webhooks", hasSize(2)))
                .andExpect(jsonPath("$.webhooks[0].type").value("payment.succeeded"))
                .andExpect(jsonPath("$.webhooks[1].subjectId").value(refundId));
    }

    @Test
    void aDeclinedPaymentTouchesNoLedgerAccount() throws Exception {
        TestMerchant m = signup("shop@example.com");
        UUID id = createPaymentId(m, 49_900);
        payWithCard(id, DECLINED_CARD);

        trace(m, id).andExpect(jsonPath("$.attempts[0].outcome").value("DECLINED"))
                .andExpect(jsonPath("$.ledger", hasSize(0)))
                .andExpect(jsonPath("$.webhooks[0].type").value("payment.failed"));
    }

    @Test
    void otherMerchantsAndAnonymousCallersCannotSeeIt() throws Exception {
        TestMerchant owner = signup("owner@example.com");
        TestMerchant other = signup("other@example.com");
        UUID id = createPaymentId(owner, 49_900);

        trace(other, id).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/payments/" + id + "/trace")).andExpect(status().isUnauthorized());
    }

    /** The checkout page is public, so it may name the bank but must not leak fees or ledger data. */
    @Test
    void publicCheckoutDoesNotExposeInternals() throws Exception {
        TestMerchant m = signup("shop@example.com");
        UUID id = createPaymentId(m, 49_900);
        payWithCard(id, GOOD_CARD)
                .andExpect(jsonPath("$.acquirer").isNotEmpty())
                .andExpect(jsonPath("$.feeAmount").doesNotExist())
                .andExpect(jsonPath("$.bankReference").doesNotExist())
                .andExpect(jsonPath("$.ledger").doesNotExist());
    }
}
