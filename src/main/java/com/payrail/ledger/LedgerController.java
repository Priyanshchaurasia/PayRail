package com.payrail.ledger;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.payrail.auth.AuthInterceptor;

@RestController
@RequestMapping("/api/v1/ledger")
public class LedgerController {

    public record BalanceResponse(String accountCode, String currency, long balance) {
    }

    private final LedgerService ledger;

    public LedgerController(LedgerService ledger) {
        this.ledger = ledger;
    }

    /** How much PayRail currently owes this merchant, in paise. */
    @GetMapping("/balance")
    public BalanceResponse balance(@RequestAttribute(AuthInterceptor.MERCHANT_ID) UUID merchantId) {
        LedgerAccount account = ledger.merchantAccount(merchantId);
        return new BalanceResponse(account.getCode(), account.getCurrency(), account.getBalance());
    }
}
