package com.payrail;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * Starts the whole app against the test database and checks that Flyway created
 * the schema, including the two system ledger accounts.
 * Needs Postgres running (docker compose up -d), which also creates payrail_test.
 */
@SpringBootTest
@ActiveProfiles("test")
class SchemaMigrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void migrationsCreateCoreTables() {
        Integer tables = jdbc.queryForObject("""
                SELECT count(*) FROM information_schema.tables
                WHERE table_schema = 'public' AND table_name IN
                ('merchants','payments','refunds','ledger_accounts','ledger_transactions',
                 'ledger_entries','idempotency_keys','webhook_events',
                 'reconciliation_runs','reconciliation_items')
                """, Integer.class);
        assertThat(tables).isEqualTo(10);
    }

    @Test
    void systemLedgerAccountsAreSeeded() {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM ledger_accounts WHERE code IN ('PLATFORM_BANK','PLATFORM_FEES')",
                Integer.class);
        assertThat(count).isEqualTo(2);
    }
}
