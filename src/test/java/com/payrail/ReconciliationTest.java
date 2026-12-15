package com.payrail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

import com.payrail.support.IntegrationTest;

import tools.jackson.databind.JsonNode;

class ReconciliationTest extends IntegrationTest {

    private final LocalDate today = LocalDate.now(ZoneOffset.UTC);

    private ResultActions upload(TestMerchant m, String csv) throws Exception {
        return mvc.perform(multipart("/api/v1/reconciliation/runs")
                .file(new MockMultipartFile("file", "settlement.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                .param("date", today.toString())
                .header("Authorization", "Bearer " + m.apiKey()));
    }

    private List<String> capturedReferences(TestMerchant m, int count) throws Exception {
        List<String> refs = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            UUID id = createPaymentId(m, 10_000 * (i + 1));
            payWithCard(id, GOOD_CARD);
            refs.add(jdbc.queryForObject("SELECT bank_reference FROM payments WHERE id = ?", String.class, id));
        }
        return refs;
    }

    @Test
    void perfectFileMatchesEverything() throws Exception {
        TestMerchant m = signup("shop@example.com");
        List<String> refs = capturedReferences(m, 2);
        String csv = "bank_reference,amount\n" + refs.get(0) + ",10000\n" + refs.get(1) + ",20000\n";

        upload(m, csv).andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalRecords").value(2))
                .andExpect(jsonPath("$.matchedCount").value(2))
                .andExpect(jsonPath("$.mismatchedCount").value(0))
                .andExpect(jsonPath("$.status").value("COMPLETED"));
    }

    @Test
    void findsEveryKindOfMismatch() throws Exception {
        TestMerchant m = signup("shop@example.com");
        List<String> refs = capturedReferences(m, 3);
        String csv = refs.get(0) + ",10000\n"      // matched
                + refs.get(1) + ",19900\n"          // ₹1 short -> AMOUNT_MISMATCH
                + "BNKNOTOURS,5000\n";              // unknown -> MISSING_IN_LEDGER
                                                    // refs[2] absent -> MISSING_IN_BANK

        JsonNode run = readJson(upload(m, csv).andExpect(status().isCreated())
                .andExpect(jsonPath("$.matchedCount").value(1))
                .andExpect(jsonPath("$.mismatchedCount").value(3)).andReturn());

        List<String> results = new ArrayList<>();
        run.get("items").forEach(i -> results.add(i.get("bankReference").asString() + ":" + i.get("result").asString()));
        assertThat(results).containsExactlyInAnyOrder(
                refs.get(0) + ":MATCHED",
                refs.get(1) + ":AMOUNT_MISMATCH",
                "BNKNOTOURS:MISSING_IN_LEDGER",
                refs.get(2) + ":MISSING_IN_BANK");
    }

    @Test
    void sampleFileProducesTheThreeDemoProblems() throws Exception {
        TestMerchant m = signup("shop@example.com");
        capturedReferences(m, 3);
        String csv = mvc.perform(get("/api/v1/reconciliation/sample-settlement").param("date", today.toString())
                        .header("Authorization", "Bearer " + m.apiKey()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        upload(m, csv).andExpect(jsonPath("$.matchedCount").value(1))
                .andExpect(jsonPath("$.mismatchedCount").value(3));
    }

    @Test
    void malformedFileIsRejectedWithLineNumber() throws Exception {
        TestMerchant m = signup("shop@example.com");
        upload(m, "bank_reference,amount\nBNK1,abc\n")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Line 2: amount must be a whole number of paise"));
    }

    @Test
    void runsAreListedAndPrivateToTheMerchant() throws Exception {
        TestMerchant alice = signup("alice@example.com");
        TestMerchant bob = signup("bob@example.com");
        String runId = readJson(upload(alice, "BNKX,100\n").andReturn()).get("id").asString();

        mvc.perform(get("/api/v1/reconciliation/runs").header("Authorization", "Bearer " + alice.apiKey()))
                .andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/api/v1/reconciliation/runs/" + runId).header("Authorization", "Bearer " + bob.apiKey()))
                .andExpect(status().isNotFound());
    }
}
