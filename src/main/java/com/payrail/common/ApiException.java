package com.payrail.common;

import org.springframework.http.HttpStatus;

/**
 * Throw this from any service to return a clean error to the client, e.g.
 * throw new ApiException(HttpStatus.NOT_FOUND, "PAYMENT_NOT_FOUND", "No payment with that id");
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public ApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
