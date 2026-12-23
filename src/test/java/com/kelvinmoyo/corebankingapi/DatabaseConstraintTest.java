package com.kelvinmoyo.corebankingapi;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Raw SQL against real Postgres: the database itself must refuse these states.
// Rolled back after each test (one rejected statement per test, since it aborts the tx).
@SpringBootTest
@Transactional
class DatabaseConstraintTest {

    @Autowired JdbcTemplate jdbc;

    private long accountId() {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        Long cid = jdbc.queryForObject(
                "insert into customers (created_at, email, first_name, last_name, password_hash, role) "
                        + "values (now(), ?, 'C', 'T', 'x', 'CUSTOMER') returning id", Long.class, "dbc-" + tag + "@test.com");
        return jdbc.queryForObject(
                "insert into accounts (account_number, account_type, balance, created_at, customer_id) "
                        + "values (?, 'CHECKING', 10.00, now(), ?) returning id", Long.class, "ACC-DB" + tag, cid);
    }

    private long ledgerLineId(long accountId) {
        Long eid = jdbc.queryForObject(
                "insert into journal_entries (created_at, type) values (now(), 'DEPOSIT') returning id", Long.class);
        return jdbc.queryForObject(
                "insert into ledger_lines (amount, created_at, side, account_id, journal_entry_id) "
                        + "values (5.00, now(), 'CREDIT', ?, ?) returning id", Long.class, accountId, eid);
    }

    @Test
    void negativeBalanceIsRejected() {
        long id = accountId();
        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update("update accounts set balance = -0.01 where id = ?", id));
    }

    @Test
    void transferTypesAreAllowedInTransactions() {
        long id = accountId();
        assertDoesNotThrow(() -> jdbc.update(
                "insert into transactions (amount, balance_after, created_at, type, account_id) "
                        + "values (1.00, 9.00, now(), 'TRANSFER_OUT', ?)", id));
    }

    @Test
    void unknownTransactionTypeIsRejected() {
        long id = accountId();
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "insert into transactions (amount, balance_after, created_at, type, account_id) "
                        + "values (1.00, 9.00, now(), 'BOGUS', ?)", id));
    }

    @Test
    void nonPositiveLedgerAmountIsRejected() {
        long id = accountId();
        Long eid = jdbc.queryForObject(
                "insert into journal_entries (created_at, type) values (now(), 'DEPOSIT') returning id", Long.class);
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "insert into ledger_lines (amount, created_at, side, account_id, journal_entry_id) "
                        + "values (0, now(), 'CREDIT', ?, ?)", id, eid));
    }

    @Test
    void ledgerLineUpdateIsBlockedByTrigger() {
        long lineId = ledgerLineId(accountId());
        DataAccessException e = assertThrows(DataAccessException.class,
                () -> jdbc.update("update ledger_lines set amount = 1.00 where id = ?", lineId));
        assertTrue(e.getMessage().contains("append-only"), e.getMessage());
    }

    @Test
    void ledgerLineDeleteIsBlockedByTrigger() {
        long lineId = ledgerLineId(accountId());
        DataAccessException e = assertThrows(DataAccessException.class,
                () -> jdbc.update("delete from ledger_lines where id = ?", lineId));
        assertTrue(e.getMessage().contains("append-only"), e.getMessage());
    }
}
