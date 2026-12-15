package com.payrail;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.payrail.auth.JwtService;

import tools.jackson.databind.json.JsonMapper;

class JwtServiceTest {

    private final JwtService jwt = new JwtService("test-secret-0123456789abcdef0123456789", Duration.ofHours(1),
            JsonMapper.builder().build());

    @Test
    void validTokenRoundTrips() {
        UUID id = UUID.randomUUID();
        assertThat(jwt.verify(jwt.issue(id))).contains(id);
    }

    @Test
    void tamperedPayloadIsRejected() {
        String[] parts = jwt.issue(UUID.randomUUID()).split("\\.");
        String forged = parts[0] + "." + parts[1].substring(0, parts[1].length() - 2) + "AA" + "." + parts[2];
        assertThat(jwt.verify(forged)).isEmpty();
    }

    @Test
    void tokenSignedWithAnotherSecretIsRejected() {
        JwtService other = new JwtService("another-secret-0123456789abcdef012345", Duration.ofHours(1),
                JsonMapper.builder().build());
        assertThat(jwt.verify(other.issue(UUID.randomUUID()))).isEmpty();
    }

    @Test
    void expiredTokenIsRejected() {
        JwtService shortLived = new JwtService("test-secret-0123456789abcdef0123456789", Duration.ofSeconds(-1),
                JsonMapper.builder().build());
        assertThat(shortLived.verify(shortLived.issue(UUID.randomUUID()))).isEmpty();
    }

    @Test
    void garbageIsRejected() {
        assertThat(jwt.verify("not.a.jwt")).isEmpty();
        assertThat(jwt.verify("")).isEmpty();
    }
}
