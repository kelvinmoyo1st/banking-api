package com.kelvinmoyo.corebankingapi;

import com.kelvinmoyo.corebankingapi.entity.Account;
import com.kelvinmoyo.corebankingapi.entity.AccountType;
import com.kelvinmoyo.corebankingapi.entity.JournalEntry;
import com.kelvinmoyo.corebankingapi.entity.TransactionType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JournalEntryTest {

    private Account account(String number) {
        return new Account(number, null, AccountType.CHECKING, BigDecimal.ZERO);
    }

    @Test
    void balancedEntryPasses() {
        JournalEntry e = new JournalEntry(TransactionType.TRANSFER_OUT);
        e.debit(account("A"), new BigDecimal("10.00"));
        e.credit(account("B"), new BigDecimal("10.00"));
        assertDoesNotThrow(e::assertBalanced);
    }

    @Test
    void unbalancedEntryIsRejected() {
        JournalEntry e = new JournalEntry(TransactionType.TRANSFER_OUT);
        e.debit(account("A"), new BigDecimal("10.00"));
        e.credit(account("B"), new BigDecimal("9.99"));
        assertThrows(IllegalStateException.class, e::assertBalanced);
    }

    @Test
    void singleLineEntryIsRejected() {
        JournalEntry e = new JournalEntry(TransactionType.DEPOSIT);
        e.credit(account("A"), new BigDecimal("10.00"));
        assertThrows(IllegalStateException.class, e::assertBalanced);
    }

    @Test
    void nonPositiveAmountIsRejected() {
        JournalEntry e = new JournalEntry(TransactionType.DEPOSIT);
        assertThrows(IllegalArgumentException.class, () -> e.debitCash(BigDecimal.ZERO));
        assertThrows(IllegalArgumentException.class, () -> e.creditCash(new BigDecimal("-1.00")));
    }
}
