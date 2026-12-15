package com.payrail.payment;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.payrail.common.ApiException;
import com.payrail.ledger.LedgerAccount;
import com.payrail.ledger.LedgerService;
import com.payrail.ledger.Posting;
import com.payrail.merchant.Merchant;
import com.payrail.merchant.MerchantRepository;
import com.payrail.payment.PaymentDtos.CheckoutView;
import com.payrail.payment.PaymentDtos.CreatePaymentRequest;
import com.payrail.payment.PaymentDtos.PageResponse;
import com.payrail.payment.PaymentDtos.PayRequest;
import com.payrail.payment.PaymentDtos.PaymentResponse;
import com.payrail.routing.AcquirerSimulator;
import com.payrail.routing.RoutingService;
import com.payrail.webhook.WebhookPublisher;

@Service
public class PaymentService {

    private final PaymentRepository payments;
    private final MerchantRepository merchants;
    private final LedgerService ledger;
    private final RoutingService routing;
    private final WebhookPublisher webhooks;

    public PaymentService(PaymentRepository payments, MerchantRepository merchants, LedgerService ledger,
                          RoutingService routing, WebhookPublisher webhooks) {
        this.payments = payments;
        this.merchants = merchants;
        this.ledger = ledger;
        this.routing = routing;
        this.webhooks = webhooks;
    }

    @Transactional
    public PaymentResponse create(UUID merchantId, CreatePaymentRequest req) {
        Payment payment = new Payment(merchantId, req.amount(), req.currencyOrDefault(), req.description(),
                req.customerEmail());
        return PaymentResponse.of(payments.save(payment));
    }

    @Transactional(readOnly = true)
    public PaymentResponse get(UUID merchantId, UUID paymentId) {
        return PaymentResponse.of(find(merchantId, paymentId));
    }

    @Transactional(readOnly = true)
    public PageResponse<PaymentResponse> list(UUID merchantId, PaymentStatus status, int page, int size) {
        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, 100),
                Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<Payment> result = status == null
                ? payments.findByMerchantId(merchantId, pageable)
                : payments.findByMerchantIdAndStatus(merchantId, status, pageable);
        List<PaymentResponse> items = result.getContent().stream().map(PaymentResponse::of).toList();
        return new PageResponse<>(items, result.getNumber(), result.getSize(), result.getTotalElements(),
                result.getTotalPages());
    }

    @Transactional(readOnly = true)
    public CheckoutView checkoutView(UUID paymentId) {
        Payment p = payments.findById(paymentId).orElseThrow(PaymentService::notFound);
        Merchant m = merchants.findById(p.getMerchantId()).orElseThrow();
        return new CheckoutView(p.getId(), m.getName(), p.getAmount(), p.getCurrency(), p.getDescription(),
                p.getStatus(), p.getFailureReason(), p.getAcquirer());
    }

    /**
     * The customer pays on the checkout page. In one DB transaction we:
     *  1. lock the payment row (so a double click can't charge twice),
     *  2. let RoutingService pick the best acquirer and fail over if it's down,
     *  3. update the status, and if approved, post to the ledger and queue a webhook.
     * If anything throws, everything rolls back together.
     *
     * (A real gateway would not hold a DB lock while calling an external bank;
     * it would mark PROCESSING, commit, call the bank, then update. The simulated
     * acquirers answer in milliseconds, so we keep it simple here.)
     */
    @Transactional
    public CheckoutView pay(UUID paymentId, PayRequest req) {
        Payment payment = payments.lockById(paymentId).orElseThrow(PaymentService::notFound);
        payment.startProcessing(req.method());

        RoutingService.Routed result = routing.route(payment.getId(), payment.getMerchantId(), payment.getAmount(), req);
        if (result.outcome() == AcquirerSimulator.Outcome.APPROVED) {
            Merchant merchant = merchants.findById(payment.getMerchantId()).orElseThrow();
            long fee = feeFor(payment.getAmount(), merchant.getFeeBps());
            payment.markSucceeded(result.bankReference(), fee, result.acquirer());
            postCapture(payment, fee);
            webhooks.publish(payment.getMerchantId(), "payment.succeeded", PaymentResponse.of(payment));
        } else {
            payment.markFailed(result.message(), result.acquirer());
            webhooks.publish(payment.getMerchantId(), "payment.failed", PaymentResponse.of(payment));
        }
        return checkoutView(paymentId);
    }

    /** Fee in basis points, rounded down: 200 bps of 1000 = 20. */
    static long feeFor(long amount, int feeBps) {
        return Math.multiplyExact(amount, (long) feeBps) / 10_000;
    }

    /**
     * Customer paid X: the money lands in PayRail's bank (DEBIT asset).
     * We now owe the merchant X - fee (CREDIT liability) and earned the fee (CREDIT revenue).
     */
    private void postCapture(Payment payment, long fee) {
        UUID merchantAccount = ledger.merchantAccountId(payment.getMerchantId());
        List<Posting> postings = fee > 0
                ? List.of(Posting.debit(LedgerAccount.PLATFORM_BANK, payment.getAmount()),
                          Posting.credit(merchantAccount, payment.getAmount() - fee),
                          Posting.credit(LedgerAccount.PLATFORM_FEES, fee))
                : List.of(Posting.debit(LedgerAccount.PLATFORM_BANK, payment.getAmount()),
                          Posting.credit(merchantAccount, payment.getAmount()));
        ledger.post(LedgerService.REF_PAYMENT, payment.getId(), "Payment captured", postings);
    }

    private Payment find(UUID merchantId, UUID paymentId) {
        return payments.findByIdAndMerchantId(paymentId, merchantId).orElseThrow(PaymentService::notFound);
    }

    static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "PAYMENT_NOT_FOUND", "No payment with that id");
    }
}
