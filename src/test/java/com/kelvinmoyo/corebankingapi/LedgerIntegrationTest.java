package com.kelvinmoyo.corebankingapi;

import com.kelvinmoyo.corebankingapi.dto.TransactionRequest;
import com.kelvinmoyo.corebankingapi.dto.TransferRequest;
import com.kelvinmoyo.corebankingapi.entity.Account;
import com.kelvinmoyo.corebankingapi.entity.AccountType;
import com.kelvinmoyo.corebankingapi.entity.Customer;
import com.kelvinmoyo.corebankingapi.exception.InsufficientFundsException;
import com.kelvinmoyo.corebankingapi.repository.AccountRepository;
import com.kelvinmoyo.corebankingapi.repository.CustomerRepository;
import com.kelvinmoyo.corebankingapi.repository.LedgerLineRepository;
import com.kelvinmoyo.corebankingapi.service.AccountService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Single-threaded and rolled back after each test, so @Transactional is fine here.
@SpringBootTest
@Transactional
class LedgerIntegrationTest {

    @Autowired AccountService accountService;
    @Autowired AccountRepository accountRepository;
    @Autowired CustomerRepository customerRepository;
    @Autowired LedgerLineRepository ledgerLineRepository;

    private String emailA;
    private Account a;
    private Account b;

    private void setUpAccounts() {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        emailA = "led-" + tag + "-a@test.com";
        Customer ca = customerRepository.save(new Customer("Led", "A", emailA, "unused-hash"));
        Customer cb = customerRepository.save(new Customer("Led", "B", "led-" + tag + "-b@test.com", "unused-hash"));
        a = accountRepository.save(new Account("ACC-LA" + tag, ca, AccountType.CHECKING, BigDecimal.ZERO));
        b = accountRepository.save(new Account("ACC-LB" + tag, cb, AccountType.CHECKING, BigDecimal.ZERO));
    }

    private TransactionRequest req(Long accountId, String amount) {
        TransactionRequest r = new TransactionRequest();
        r.setAccountId(accountId);
        r.setAmount(new BigDecimal(amount));
        return r;
    }

    private BigDecimal net(Long accountId) {
        BigDecimal n = ledgerLineRepository.netCredits(accountId);
        return n == null ? BigDecimal.ZERO : n;
    }

    @Test
    void everyMovementIsBalancedAndBalancesMatchTheLedger() {
        setUpAccounts();
        accountService.deposit(req(a.getId(), "100.00"), null, emailA);
        accountService.withdraw(req(a.getId(), "30.00"), null, emailA);
        TransferRequest t = new TransferRequest();
        t.setFromAccountId(a.getId());
        t.setToAccountId(b.getId());
        t.setAmount(new BigDecimal("25.00"));
        accountService.transfer(t, null, emailA);

        assertEquals(0, a.getBalance().compareTo(new BigDecimal("45.00")), "balance A");
        assertEquals(0, b.getBalance().compareTo(new BigDecimal("25.00")), "balance B");
        assertEquals(0, net(a.getId()).compareTo(a.getBalance()), "ledger-implied A = " + net(a.getId()));
        assertEquals(0, net(b.getId()).compareTo(b.getBalance()), "ledger-implied B = " + net(b.getId()));

        BigDecimal imbalance = ledgerLineRepository.imbalanceForJournalsTouching(List.of(a.getId(), b.getId()));
        assertEquals(0, imbalance.compareTo(BigDecimal.ZERO), "debits - credits = " + imbalance);

        assertEquals(3, ledgerLineRepository.findByAccountId(a.getId()).size());
        assertEquals(1, ledgerLineRepository.findByAccountId(b.getId()).size());
    }

    @Test
    void rejectedWithdrawalWritesNoLedgerLines() {
        setUpAccounts();
        assertThrows(InsufficientFundsException.class,
                () -> accountService.withdraw(req(a.getId(), "10.00"), null, emailA));
        assertTrue(ledgerLineRepository.findByAccountId(a.getId()).isEmpty());
    }
}
