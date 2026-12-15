package com.payrail.auth;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.payrail.auth.AuthDtos.LoginRequest;
import com.payrail.auth.AuthDtos.LoginResponse;
import com.payrail.auth.AuthDtos.SignupRequest;
import com.payrail.auth.AuthDtos.SignupResponse;
import com.payrail.common.ApiException;
import com.payrail.ledger.LedgerService;
import com.payrail.merchant.Merchant;
import com.payrail.merchant.MerchantRepository;

@Service
public class AuthService {

    private final MerchantRepository merchants;
    private final LedgerService ledger;
    private final JwtService jwt;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder();

    public AuthService(MerchantRepository merchants, LedgerService ledger, JwtService jwt) {
        this.merchants = merchants;
        this.ledger = ledger;
        this.jwt = jwt;
    }

    /** Creates the merchant and its ledger account in one transaction: both happen or neither does. */
    @Transactional
    public SignupResponse signup(SignupRequest req) {
        String email = req.email().trim().toLowerCase();
        if (merchants.existsByEmailIgnoreCase(email)) {
            throw new ApiException(HttpStatus.CONFLICT, "EMAIL_TAKEN", "An account with this email already exists");
        }
        ApiKeys.Generated key = ApiKeys.generate();
        String webhookSecret = "whsec_" + ApiKeys.randomHex(16);
        Merchant merchant = new Merchant(req.name().trim(), email, passwords.encode(req.password()),
                key.prefix(), key.hash(), webhookSecret);
        merchants.save(merchant);
        ledger.openMerchantAccount(merchant.getId());
        return new SignupResponse(merchant.getId(), merchant.getName(), merchant.getEmail(),
                key.fullKey(), webhookSecret, jwt.issue(merchant.getId()));
    }

    @Transactional(readOnly = true)
    public LoginResponse login(LoginRequest req) {
        // Same error for "no such email" and "wrong password", so attackers can't discover which emails exist.
        Merchant merchant = merchants.findByEmailIgnoreCase(req.email().trim())
                .filter(m -> passwords.matches(req.password(), m.getPasswordHash()))
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS",
                        "Email or password is incorrect"));
        return new LoginResponse(merchant.getId(), merchant.getName(), jwt.issue(merchant.getId()));
    }
}
