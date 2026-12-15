package com.payrail.auth;

import java.util.Optional;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import com.payrail.common.ApiException;
import com.payrail.merchant.MerchantRepository;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Runs before every protected controller method. Accepts either:
 *   Authorization: Bearer sk_test_...   (secret API key, used by the merchant's server)
 *   Authorization: Bearer eyJ...        (JWT, used by the merchant dashboard in the browser)
 * and stores the authenticated merchant's id as the request attribute "merchantId".
 * Controllers read it with @RequestAttribute(AuthInterceptor.MERCHANT_ID) UUID merchantId.
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    public static final String MERCHANT_ID = "merchantId";

    private final MerchantRepository merchants;
    private final JwtService jwt;

    public AuthInterceptor(MerchantRepository merchants, JwtService jwt) {
        this.merchants = merchants;
        this.jwt = jwt;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true; // CORS preflight
        }
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            throw unauthorized();
        }
        String token = header.substring("Bearer ".length()).trim();
        UUID merchantId = (token.startsWith(ApiKeys.PREFIX) ? fromApiKey(token) : jwt.verify(token))
                .orElseThrow(AuthInterceptor::unauthorized);
        request.setAttribute(MERCHANT_ID, merchantId);
        return true;
    }

    private Optional<UUID> fromApiKey(String key) {
        String prefix = ApiKeys.prefixOf(key);
        if (prefix == null) {
            return Optional.empty();
        }
        return merchants.findByApiKeyPrefix(prefix)
                .filter(m -> ApiKeys.matches(key, m.getApiKeyHash()))
                .map(m -> m.getId());
    }

    private static ApiException unauthorized() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Missing or invalid credentials");
    }
}
