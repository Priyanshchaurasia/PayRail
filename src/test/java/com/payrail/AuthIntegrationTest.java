package com.payrail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import com.payrail.support.IntegrationTest;

class AuthIntegrationTest extends IntegrationTest {

    @Test
    void signupReturnsApiKeyOnceAndStoresOnlyItsHash() throws Exception {
        TestMerchant m = signup("shop@example.com");

        assertThat(m.apiKey()).startsWith("sk_test_");
        String storedHash = jdbc.queryForObject("SELECT api_key_hash FROM merchants WHERE id = ?",
                String.class, m.id());
        assertThat(storedHash).isNotEqualTo(m.apiKey()).hasSize(64);
        String passwordHash = jdbc.queryForObject("SELECT password_hash FROM merchants WHERE id = ?",
                String.class, m.id());
        assertThat(passwordHash).startsWith("$2"); // BCrypt
    }

    @Test
    void signupOpensAZeroBalanceLedgerAccount() throws Exception {
        TestMerchant m = signup("shop@example.com");
        assertThat(merchantBalance(m)).isZero();
    }

    @Test
    void duplicateEmailIsRejected() throws Exception {
        signup("shop@example.com");
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(toJson(Map.of("name", "X", "email", "SHOP@example.com", "password", "secret123"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));
    }

    @Test
    void signupValidatesInput() throws Exception {
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(toJson(Map.of("name", "", "email", "not-an-email", "password", "short"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fields.email").exists())
                .andExpect(jsonPath("$.fields.password").exists());
    }

    @Test
    void loginWithCorrectPasswordGivesWorkingJwt() throws Exception {
        signup("shop@example.com");
        String token = readJson(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(toJson(Map.of("email", "shop@example.com", "password", "secret123"))))
                .andExpect(status().isOk()).andReturn()).get("token").asString();

        mvc.perform(get("/api/v1/ledger/balance").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(0));
    }

    @Test
    void loginWithWrongPasswordFails() throws Exception {
        signup("shop@example.com");
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(toJson(Map.of("email", "shop@example.com", "password", "wrong-password"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void protectedEndpointsNeedValidCredentials() throws Exception {
        TestMerchant m = signup("shop@example.com");
        mvc.perform(get("/api/v1/payments")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/payments").header("Authorization", "Bearer sk_test_deadbeef_wrong"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/payments").header("Authorization", "Bearer " + m.token() + "x"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/payments").header("Authorization", "Bearer " + m.apiKey()))
                .andExpect(status().isOk());
    }
}
