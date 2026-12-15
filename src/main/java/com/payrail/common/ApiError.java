package com.payrail.common;

import java.time.Instant;
import java.util.Map;

/**
 * The single JSON shape every error response uses, so API clients only have to
 * handle one format. Example:
 * {"code":"VALIDATION_FAILED","message":"Request is invalid","fields":{"amount":"must be greater than 0"},"timestamp":"..."}
 */
public record ApiError(String code, String message, Map<String, String> fields, Instant timestamp) {

    public static ApiError of(String code, String message) {
        return new ApiError(code, message, Map.of(), Instant.now());
    }
}
