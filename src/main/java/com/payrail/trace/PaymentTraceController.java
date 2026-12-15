package com.payrail.trace;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.payrail.auth.AuthInterceptor;
import com.payrail.trace.PaymentTraceService.PaymentTrace;

/** Behind the dashboard's Inspect button: everything one payment changed. */
@RestController
@RequestMapping("/api/v1/payments/{id}/trace")
public class PaymentTraceController {

    private final PaymentTraceService traces;

    public PaymentTraceController(PaymentTraceService traces) {
        this.traces = traces;
    }

    @GetMapping
    public PaymentTrace trace(@RequestAttribute(AuthInterceptor.MERCHANT_ID) UUID merchantId, @PathVariable UUID id) {
        return traces.trace(merchantId, id);
    }
}
