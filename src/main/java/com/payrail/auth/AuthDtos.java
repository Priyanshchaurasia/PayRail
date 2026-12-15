package com.payrail.auth;

import java.util.UUID;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Request and response bodies for /api/v1/auth. Java records = immutable data classes. */
public final class AuthDtos {

    private AuthDtos() {
    }

    public record SignupRequest(
            @NotBlank @Size(max = 120) String name,
            @NotBlank @Email String email,
            @NotBlank @Size(min = 8, max = 72) String password) {
    }

    /** apiKey is returned only once, at signup. We can't show it again because we only store its hash. */
    public record SignupResponse(UUID merchantId, String name, String email, String apiKey,
                                 String webhookSecret, String token) {
    }

    public record LoginRequest(@NotBlank @Email String email, @NotBlank String password) {
    }

    public record LoginResponse(UUID merchantId, String name, String token) {
    }
}
