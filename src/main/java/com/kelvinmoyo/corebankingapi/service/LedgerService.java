package com.kelvinmoyo.corebankingapi.service;

import com.kelvinmoyo.corebankingapi.entity.Account;
import com.kelvinmoyo.corebankingapi.entity.JournalEntry;
import com.kelvinmoyo.corebankingapi.entity.TransactionType;
import com.kelvinmoyo.corebankingapi.repository.JournalEntryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

// MANDATORY: ledger entries may only be written inside the transaction that moves the
// money, so a balance change and its journal entry commit or roll back together.
@Service
public class LedgerService {

    private final JournalEntryRepository journalEntryRepository;

    public LedgerService(JournalEntryRepository journalEntryRepository) {
        this.journalEntryRepository = journalEntryRepository;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public JournalEntry postDeposit(Account account, BigDecimal amount) {
        JournalEntry entry = new JournalEntry(TransactionType.DEPOSIT);
        entry.debitCash(amount);
        entry.credit(account, amount);
        return post(entry);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public JournalEntry postWithdrawal(Account account, BigDecimal amount) {
        JournalEntry entry = new JournalEntry(TransactionType.WITHDRAWAL);
        entry.debit(account, amount);
        entry.creditCash(amount);
        return post(entry);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public JournalEntry postTransfer(Account from, Account to, BigDecimal amount) {
        JournalEntry entry = new JournalEntry(TransactionType.TRANSFER_OUT);
        entry.debit(from, amount);
        entry.credit(to, amount);
        return post(entry);
    }

    private JournalEntry post(JournalEntry entry) {
        entry.assertBalanced();
        return journalEntryRepository.save(entry);
    }
}
