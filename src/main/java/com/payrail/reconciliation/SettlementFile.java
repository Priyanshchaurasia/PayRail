package com.payrail.reconciliation;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;

import com.payrail.common.ApiException;

/**
 * Parses the bank's settlement CSV. Format (header optional):
 *
 *   bank_reference,amount
 *   BNK1A2B3C4D,49900
 *   BNK9F8E7D6C,100000
 *
 * amount is in paise. Returns reference -> amount, keeping file order.
 */
public final class SettlementFile {

    public static final String HEADER = "bank_reference,amount";
    private static final int MAX_ROWS = 100_000;

    private SettlementFile() {
    }

    public static Map<String, Long> parse(InputStream in) {
        Map<String, Long> rows = new LinkedHashMap<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            int lineNo = 0;
            while ((line = reader.readLine()) != null) {
                lineNo++;
                line = line.strip();
                if (line.isEmpty() || (lineNo == 1 && line.toLowerCase().startsWith("bank_reference"))) {
                    continue;
                }
                String[] cols = line.split(",");
                if (cols.length < 2) {
                    throw bad(lineNo, "expected 2 columns: bank_reference,amount");
                }
                String reference = cols[0].strip();
                long amount;
                try {
                    amount = Long.parseLong(cols[1].strip());
                } catch (NumberFormatException e) {
                    throw bad(lineNo, "amount must be a whole number of paise");
                }
                if (reference.isEmpty() || amount <= 0) {
                    throw bad(lineNo, "reference must be present and amount must be positive");
                }
                if (rows.put(reference, amount) != null) {
                    throw bad(lineNo, "duplicate bank_reference " + reference);
                }
                if (rows.size() > MAX_ROWS) {
                    throw bad(lineNo, "file has too many rows");
                }
            }
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FILE", "Could not read the settlement file");
        }
        return rows;
    }

    private static ApiException bad(int lineNo, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FILE", "Line " + lineNo + ": " + message);
    }
}
