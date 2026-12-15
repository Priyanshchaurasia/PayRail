package com.payrail.refund;

import java.util.List;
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
import org.springframework.web.bind.annotation.RestController;

import com.payrail.auth.AuthInterceptor;
import com.payrail.idempotency.IdempotencyService;
import com.payrail.refund.RefundDtos.CreateRefundRequest;
import com.payrail.refund.RefundDtos.RefundResponse;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/payments/{paymentId}/refunds")
public class RefundController {

    private final RefundService refunds;
    private final IdempotencyService idempotency;

    public RefundController(RefundService refunds, IdempotencyService idempotency) {
        this.refunds = refunds;
        this.idempotency = idempotency;
    }

    @PostMapping
    public ResponseEntity<String> create(@RequestAttribute(AuthInterceptor.MERCHANT_ID) UUID merchantId,
                                         @PathVariable UUID paymentId,
                                         @RequestHeader("Idempotency-Key") String idempotencyKey,
                                         @Valid @RequestBody CreateRefundRequest req) {
        return idempotency.execute(merchantId, idempotencyKey, "POST /payments/" + paymentId + "/refunds", req,
                () -> new IdempotencyService.Outcome(HttpStatus.CREATED,
                        refunds.create(merchantId, paymentId, req)));
    }

    @GetMapping
    public List<RefundResponse> list(@RequestAttribute(AuthInterceptor.MERCHANT_ID) UUID merchantId,
                                     @PathVariable UUID paymentId) {
        return refunds.list(merchantId, paymentId);
    }
}
