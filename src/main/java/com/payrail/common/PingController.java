package com.payrail.common;

import java.time.Instant;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Quick "is the API up?" check: GET /api/v1/ping */
@RestController
public class PingController {

    @GetMapping("/api/v1/ping")
    public Map<String, Object> ping() {
        return Map.of("service", "payrail", "status", "ok", "time", Instant.now().toString());
    }
}
