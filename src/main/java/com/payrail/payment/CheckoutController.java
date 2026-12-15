package com.payrail.payment;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.payrail.payment.PaymentDtos.CheckoutView;
import com.payrail.payment.PaymentDtos.PayRequest;

import jakarta.validation.Valid;

/** Public endpoints used by the hosted checkout page (no merchant login). */
@RestController
@RequestMapping("/api/v1/checkout")
public class CheckoutController {

    private final PaymentService payments;

    public CheckoutController(PaymentService payments) {
        this.payments = payments;
    }

    @GetMapping("/{paymentId}")
    public CheckoutView view(@PathVariable UUID paymentId) {
        return payments.checkoutView(paymentId);
    }

    @PostMapping("/{paymentId}/pay")
    public CheckoutView pay(@PathVariable UUID paymentId, @Valid @RequestBody PayRequest req) {
        return payments.pay(paymentId, req);
    }
}
