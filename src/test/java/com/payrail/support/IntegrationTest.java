package com.payrail.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import com.payrail.routing.AcquirerRegistry;
import com.payrail.routing.HealthTracker;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Base class for tests that run the real app against the payrail_test database.
 * Every test starts from an empty database (only the two system ledger accounts).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class IntegrationTest {

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected ObjectMapper json;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected AcquirerRegistry acquirers;

    @Autowired
    protected HealthTracker health;

    @BeforeEach
    void cleanDatabase() {
        // Acquirers never fail randomly in tests unless a test says so.
        acquirers.resetAll();
        health.resetAll();
        acquirers.all().forEach(a -> a.setSuccessRate(1.0));

        jdbc.execute("""
                TRUNCATE payment_attempts, ledger_entries, ledger_transactions, refunds, idempotency_keys, webhook_events,
                         reconciliation_items, reconciliation_runs, payments CASCADE
                """);
        jdbc.update("DELETE FROM ledger_accounts WHERE merchant_id IS NOT NULL");
        jdbc.update("DELETE FROM merchants");
        jdbc.update("UPDATE ledger_accounts SET balance = 0, version = 0");
    }

    /** A signed-up merchant, as the tests see it. */
    public record TestMerchant(UUID id, String apiKey, String token) {
    }

    protected TestMerchant signup(String email) throws Exception {
        JsonNode body = readJson(mvc.perform(post("/api/v1/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(toJson(Map.of("name", "Test Store", "email", email, "password", "secret123"))))
                .andExpect(status().isCreated())
                .andReturn());
        return new TestMerchant(UUID.fromString(body.get("merchantId").asString()),
                body.get("apiKey").asString(), body.get("token").asString());
    }

    protected ResultActions createPayment(TestMerchant m, long amount, String idempotencyKey) throws Exception {
        return mvc.perform(post("/api/v1/payments")
                .header("Authorization", "Bearer " + m.apiKey())
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(toJson(Map.of("amount", amount, "description", "Order #1"))));
    }

    protected UUID createPaymentId(TestMerchant m, long amount) throws Exception {
        JsonNode body = readJson(createPayment(m, amount, UUID.randomUUID().toString())
                .andExpect(status().isCreated()).andReturn());
        return UUID.fromString(body.get("id").asString());
    }

    protected ResultActions payWithCard(UUID paymentId, String cardNumber) throws Exception {
        return mvc.perform(post("/api/v1/checkout/" + paymentId + "/pay")
                .contentType(MediaType.APPLICATION_JSON)
                .content(toJson(Map.of("method", "CARD", "cardNumber", cardNumber))));
    }

    protected ResultActions refund(TestMerchant m, UUID paymentId, Long amount) throws Exception {
        String body = amount == null ? "{}" : toJson(Map.of("amount", amount));
        return mvc.perform(post("/api/v1/payments/" + paymentId + "/refunds")
                .header("Authorization", "Bearer " + m.apiKey())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    protected long balanceOf(String accountCode) {
        return jdbc.queryForObject("SELECT balance FROM ledger_accounts WHERE code = ?", Long.class, accountCode);
    }

    protected long merchantBalance(TestMerchant m) {
        return balanceOf("MERCHANT_PAYABLE:" + m.id());
    }

    protected String toJson(Object value) {
        return json.writeValueAsString(value);
    }

    protected JsonNode readJson(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }

    public static final String GOOD_CARD = "4111111111111111";
    public static final String DECLINED_CARD = "4000000000000002";
}
