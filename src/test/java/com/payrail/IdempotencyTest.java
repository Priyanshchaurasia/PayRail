package com.payrail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;

import com.payrail.support.IntegrationTest;

class IdempotencyTest extends IntegrationTest {

    @Test
    void retryWithSameKeyReturnsTheSamePayment() throws Exception {
        TestMerchant m = signup("shop@example.com");

        String first = createPayment(m, 25_000, "order-42")
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "false"))
                .andReturn().getResponse().getContentAsString();

        String second = createPayment(m, 25_000, "order-42")
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(json.readTree(second).get("id")).isEqualTo(json.readTree(first).get("id"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payments", Integer.class)).isEqualTo(1);
    }

    @Test
    void sameKeyWithDifferentBodyIsRejected() throws Exception {
        TestMerchant m = signup("shop@example.com");
        createPayment(m, 25_000, "order-42").andExpect(status().isCreated());

        createPayment(m, 99_000, "order-42")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void keysAreScopedPerMerchant() throws Exception {
        TestMerchant alice = signup("alice@example.com");
        TestMerchant bob = signup("bob@example.com");
        createPayment(alice, 25_000, "order-1").andExpect(status().isCreated());
        createPayment(bob, 25_000, "order-1").andExpect(header().string("Idempotent-Replayed", "false"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payments", Integer.class)).isEqualTo(2);
    }

    /** 10 retries fired at the same moment must still create exactly one payment. */
    @Test
    void concurrentRetriesCreateExactlyOnePayment() throws Exception {
        TestMerchant m = signup("shop@example.com");
        int threads = 10;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                Callable<Integer> call = () -> {
                    start.await();
                    return createPayment(m, 25_000, "same-key").andReturn().getResponse().getStatus();
                };
                results.add(pool.submit(call));
            }
            start.countDown();
            for (Future<Integer> f : results) {
                // 201 = created or replayed, 409 = first attempt still in progress
                assertThat(f.get()).isIn(201, 409);
            }
        } finally {
            pool.shutdown();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payments", Integer.class)).isEqualTo(1);
    }
}
