package com.payrail.refund;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.payrail.ledger.LedgerAccount;
import com.payrail.ledger.LedgerService;
import com.payrail.ledger.Posting;
import com.payrail.payment.Payment;
import com.payrail.payment.PaymentRepository;
import com.payrail.refund.RefundDtos.CreateRefundRequest;
import com.payrail.refund.RefundDtos.RefundResponse;
import com.payrail.common.ApiException;
import com.payrail.webhook.WebhookPublisher;

import org.springframework.http.HttpStatus;

@Service
public class RefundService {

    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final LedgerService ledger;
    private final WebhookPublisher webhooks;

    public RefundService(PaymentRepository payments, RefundRepository refunds, LedgerService ledger,
                         WebhookPublisher webhooks) {
        this.payments = payments;
        this.refunds = refunds;
        this.ledger = ledger;
        this.webhooks = webhooks;
    }

    /**
     * Locks the payment row first, so two refunds racing on the same payment run
     * one after the other and can never refund more than was paid.
     * The processing fee is not returned to the merchant (same as most gateways),
     * so a merchant's balance can go negative: they then owe PayRail money.
     */
    @Transactional
    public RefundResponse create(UUID merchantId, UUID paymentId, CreateRefundRequest req) {
        Payment payment = payments.lockById(paymentId)
                .filter(p -> p.getMerchantId().equals(merchantId))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PAYMENT_NOT_FOUND",
                        "No payment with that id"));
        long amount = req.amount() != null ? req.amount() : payment.refundableAmount();
        payment.addRefund(amount); // validates state and remaining amount

        Refund refund = refunds.save(new Refund(paymentId, amount, RefundStatus.SUCCEEDED, req.reason()));

        // Money goes back out of our bank (CREDIT asset) and we owe the merchant less (DEBIT liability).
        ledger.post(LedgerService.REF_REFUND, refund.getId(), "Refund for payment " + paymentId, List.of(
                Posting.debit(ledger.merchantAccountId(merchantId), amount),
                Posting.credit(LedgerAccount.PLATFORM_BANK, amount)));
        RefundResponse response = RefundResponse.of(refund);
        webhooks.publish(merchantId, "refund.succeeded", response);
        return response;
    }

    @Transactional(readOnly = true)
    public List<RefundResponse> list(UUID merchantId, UUID paymentId) {
        payments.findByIdAndMerchantId(paymentId, merchantId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PAYMENT_NOT_FOUND",
                        "No payment with that id"));
        return refunds.findByPaymentIdOrderByCreatedAtDesc(paymentId).stream().map(RefundResponse::of).toList();
    }
}
