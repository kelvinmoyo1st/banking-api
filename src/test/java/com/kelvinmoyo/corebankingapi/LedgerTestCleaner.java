package com.kelvinmoyo.corebankingapi;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;

// Test-only: deletes ledger rows touching the given accounts, using the maintenance bypass
// for the append-only triggers. The flag is transaction-local, so it never leaks.
@Component
class LedgerTestCleaner {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    LedgerTestCleaner(JdbcTemplate jdbc, PlatformTransactionManager tm) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(tm);
        // Always its own transaction, even when a @Transactional test is running.
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    void deleteJournalsTouching(Collection<Long> accountIds) {
        if (accountIds.isEmpty()) return;
        String ids = accountIds.stream().map(String::valueOf).collect(Collectors.joining(","));
        tx.executeWithoutResult(status -> {
            jdbc.queryForObject("select set_config('banking.maintenance', 'on', true)", String.class);
            List<Long> entryIds = jdbc.queryForList(
                    "select distinct journal_entry_id from ledger_lines where account_id in (" + ids + ")", Long.class);
            if (entryIds.isEmpty()) return;
            String eids = entryIds.stream().map(String::valueOf).collect(Collectors.joining(","));
            jdbc.update("delete from ledger_lines where journal_entry_id in (" + eids + ")");
            jdbc.update("delete from journal_entries where id in (" + eids + ")");
        });
    }

    // Test-only: audit rows written for @test.com actors (committed by REQUIRES_NEW).
    void purgeAuditEventsForTestActors() {
        tx.executeWithoutResult(status -> {
            jdbc.queryForObject("select set_config('banking.maintenance', 'on', true)", String.class);
            jdbc.update("delete from audit_events where actor like '%@test.com'");
        });
    }
}
