package com.kelvinmoyo.corebankingapi;

import com.kelvinmoyo.corebankingapi.dto.TransactionRequest;
import com.kelvinmoyo.corebankingapi.entity.Account;
import com.kelvinmoyo.corebankingapi.entity.AccountType;
import com.kelvinmoyo.corebankingapi.entity.Customer;
import com.kelvinmoyo.corebankingapi.entity.Transaction;
import com.kelvinmoyo.corebankingapi.entity.TransactionType;
import com.kelvinmoyo.corebankingapi.exception.InsufficientFundsException;
import com.kelvinmoyo.corebankingapi.repository.AccountRepository;
import com.kelvinmoyo.corebankingapi.repository.CustomerRepository;
import com.kelvinmoyo.corebankingapi.repository.JournalEntryRepository;
import com.kelvinmoyo.corebankingapi.repository.LedgerLineRepository;
import com.kelvinmoyo.corebankingapi.repository.TransactionRepository;
import com.kelvinmoyo.corebankingapi.service.AccountService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.fail;

// Not @Transactional: worker threads need committed data and their own transactions.
@SpringBootTest
class DepositWithdrawRaceTest {

    @Autowired AccountService accountService;
    @Autowired AccountRepository accountRepository;
    @Autowired CustomerRepository customerRepository;
    @Autowired TransactionRepository transactionRepository;
    @Autowired LedgerLineRepository ledgerLineRepository;
    @Autowired JournalEntryRepository journalEntryRepository;

    private final List<Long> accountIds = new ArrayList<>();
    private final List<Long> customerIds = new ArrayList<>();

    private record Fixture(String email, Long accountId) {}

    @AfterEach
    void cleanUp() {
        List<Long> entryIds = ledgerLineRepository.journalIdsTouching(accountIds);
        if (!entryIds.isEmpty()) {
            ledgerLineRepository.deleteByJournalIds(entryIds);
            journalEntryRepository.deleteByIds(entryIds);
        }
        for (Long id : accountIds) {
            transactionRepository.deleteAll(transactionRepository.findByAccountId(id));
        }
        accountRepository.deleteAllById(accountIds);
        customerRepository.deleteAllById(customerIds);
    }

    private Fixture fixture(String balance) {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        String email = "race-" + tag + "@test.com";
        Customer c = customerRepository.save(new Customer("Race", "Solo", email, "unused-hash"));
        Account a = accountRepository.save(new Account("ACC-DW" + tag, c, AccountType.CHECKING, new BigDecimal(balance)));
        customerIds.add(c.getId());
        accountIds.add(a.getId());
        return new Fixture(email, a.getId());
    }

    private TransactionRequest req(Long accountId, String amount) {
        TransactionRequest r = new TransactionRequest();
        r.setAccountId(accountId);
        r.setAmount(new BigDecimal(amount));
        return r;
    }

    private void runAll(int threads, Runnable task) throws Exception {
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try { go.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                    task.run();
                }));
            }
            ready.await();
            go.countDown();
            for (Future<?> f : futures) f.get(60, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    private BigDecimal ledgerSum(Long accountId, TransactionType type) {
        return transactionRepository.findByAccountId(accountId).stream()
                .filter(t -> t.getType() == type)
                .map(Transaction::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Test
    void concurrentDepositsMustNotLoseUpdates() throws Exception {
        Fixture f = fixture("0.00");
        AtomicInteger errors = new AtomicInteger();
        runAll(8, () -> {
            for (int n = 0; n < 25; n++) {
                try {
                    accountService.deposit(req(f.accountId(), "1.00"), null, f.email());
                } catch (Exception e) {
                    errors.incrementAndGet();
                }
            }
        });

        BigDecimal balance = accountRepository.findById(f.accountId()).orElseThrow().getBalance();
        List<String> problems = new ArrayList<>();
        if (errors.get() > 0) problems.add(errors.get() + " unexpected errors");
        if (balance.compareTo(new BigDecimal("200.00")) != 0) problems.add("balance " + balance + " expected 200.00");
        if (ledgerSum(f.accountId(), TransactionType.DEPOSIT).compareTo(new BigDecimal("200.00")) != 0) {
            problems.add("ledger deposits " + ledgerSum(f.accountId(), TransactionType.DEPOSIT) + " expected 200.00");
        }
        if (!problems.isEmpty()) fail(String.join("; ", problems));
    }

    @Test
    void concurrentWithdrawalsMustNeverOverspend() throws Exception {
        List<String> violations = new ArrayList<>();
        for (int round = 1; round <= 10; round++) {
            Fixture f = fixture("100.00");
            AtomicInteger ok = new AtomicInteger();
            AtomicInteger insufficient = new AtomicInteger();
            AtomicInteger errors = new AtomicInteger();
            runAll(6, () -> {
                try {
                    accountService.withdraw(req(f.accountId(), "80.00"), null, f.email());
                    ok.incrementAndGet();
                } catch (InsufficientFundsException e) {
                    insufficient.incrementAndGet();
                } catch (Exception e) {
                    errors.incrementAndGet();
                }
            });
            BigDecimal balance = accountRepository.findById(f.accountId()).orElseThrow().getBalance();
            BigDecimal ledger = ledgerSum(f.accountId(), TransactionType.WITHDRAWAL);
            List<String> problems = new ArrayList<>();
            if (ok.get() != 1) problems.add(ok.get() + " withdrawals succeeded, expected 1");
            if (insufficient.get() != 5) problems.add(insufficient.get() + " rejected, expected 5");
            if (errors.get() > 0) problems.add(errors.get() + " unexpected errors");
            if (balance.compareTo(new BigDecimal("20.00")) != 0) problems.add("balance " + balance + " expected 20.00");
            if (ledger.compareTo(new BigDecimal("80.00")) != 0) problems.add("ledger " + ledger + " expected 80.00");
            if (!problems.isEmpty()) violations.add("round " + round + ": " + String.join("; ", problems));
        }
        if (!violations.isEmpty()) fail(violations.size() + " of 10 rounds failed. First: " + violations.get(0));
    }
}
