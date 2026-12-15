package com.payrail.payment;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.payrail.auth.AuthInterceptor;
import com.payrail.idempotency.IdempotencyService;
import com.payrail.payment.PaymentDtos.CreatePaymentRequest;
import com.payrail.payment.PaymentDtos.PageResponse;
import com.payrail.payment.PaymentDtos.PaymentResponse;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {

    private final PaymentService payments;
    private final IdempotencyService idempotency;

    public PaymentController(PaymentService payments, IdempotencyService idempotency) {
        this.payments = payments;
        this.idempotency = idempotency;
    }

    /** Safe to retry: sending the same Idempotency-Key again returns the original payment. */
    @PostMapping
    public ResponseEntity<String> create(@RequestAttribute(AuthInterceptor.MERCHANT_ID) UUID merchantId,
                                         @RequestHeader("Idempotency-Key") String idempotencyKey,
                                         @Valid @RequestBody CreatePaymentRequest req) {
        return idempotency.execute(merchantId, idempotencyKey, "POST /payments", req,
                () -> new IdempotencyService.Outcome(HttpStatus.CREATED, payments.create(merchantId, req)));
    }

    @GetMapping("/{id}")
    public PaymentResponse get(@RequestAttribute(AuthInterceptor.MERCHANT_ID) UUID merchantId,
                               @PathVariable UUID id) {
        return payments.get(merchantId, id);
    }

    @GetMapping
    public PageResponse<PaymentResponse> list(@RequestAttribute(AuthInterceptor.MERCHANT_ID) UUID merchantId,
                                              @RequestParam(required = false) PaymentStatus status,
                                              @RequestParam(defaultValue = "0") int page,
                                              @RequestParam(defaultValue = "20") int size) {
        return payments.list(merchantId, status, page, size);
    }
}
