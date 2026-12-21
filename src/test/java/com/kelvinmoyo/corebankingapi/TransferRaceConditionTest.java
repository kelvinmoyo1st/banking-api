package com.kelvinmoyo.corebankingapi;

import com.kelvinmoyo.corebankingapi.dto.TransferRequest;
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
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.fail;

// Deliberately NOT @Transactional: threads need committed data and their own transactions.
// Runs on every build now that transfers are row-locked (it was gated while the bug existed).
@SpringBootTest
class TransferRaceConditionTest {

    private static final int ROUNDS = 25;
    private static final int THREADS = 6;
    private static final BigDecimal START = new BigDecimal("100.00");
    private static final BigDecimal AMOUNT = new BigDecimal("80.00");

    @Autowired AccountService accountService;
    @Autowired AccountRepository accountRepository;
    @Autowired CustomerRepository customerRepository;
    @Autowired TransactionRepository transactionRepository;
    @Autowired LedgerLineRepository ledgerLineRepository;
    @Autowired JournalEntryRepository journalEntryRepository;

    private final List<Long> accountIds = new ArrayList<>();
    private final List<Long> customerIds = new ArrayList<>();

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

    @Test
    void concurrentTransfersMustNeverOverspendOrLoseUpdates() throws Exception {
        List<String> violations = new ArrayList<>();
        for (int round = 1; round <= ROUNDS; round++) {
            String v = runRound(round);
            if (v != null) violations.add(v);
        }
        if (!violations.isEmpty()) {
            fail(violations.size() + " of " + ROUNDS + " rounds violated money invariants. First: " + violations.get(0));
        }
    }

    private String runRound(int round) throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        String ownerEmail = "race-" + tag + "-a@test.com";
        Customer owner = customerRepository.save(new Customer("Race", "Owner", ownerEmail, "unused-hash"));
        Customer payee = customerRepository.save(new Customer("Race", "Payee", "race-" + tag + "-b@test.com", "unused-hash"));
        customerIds.add(owner.getId());
        customerIds.add(payee.getId());
        Account from = accountRepository.save(new Account("ACC-RF" + tag, owner, AccountType.CHECKING, START));
        Account to = accountRepository.save(new Account("ACC-RT" + tag, payee, AccountType.CHECKING, BigDecimal.ZERO));
        accountIds.add(from.getId());
        accountIds.add(to.getId());

        AtomicInteger ok = new AtomicInteger();
        AtomicInteger insufficient = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();
        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch go = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                Callable<Object> task = () -> {
                    TransferRequest req = new TransferRequest();
                    req.setFromAccountId(from.getId());
                    req.setToAccountId(to.getId());
                    req.setAmount(AMOUNT);
                    ready.countDown();
                    go.await();                      // all threads released together
                    try {
                        accountService.transfer(req, null, ownerEmail);
                        ok.incrementAndGet();
                    } catch (InsufficientFundsException e) {
                        insufficient.incrementAndGet();
                    } catch (Exception e) {
                        errors.incrementAndGet();
                    }
                    return null;
                };
                futures.add(pool.submit(task));
            }
            ready.await();
            go.countDown();
            for (Future<Object> f : futures) f.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        int successes = ok.get();
        BigDecimal expectedFrom = START.subtract(AMOUNT.multiply(BigDecimal.valueOf(successes)));
        BigDecimal expectedTo = AMOUNT.multiply(BigDecimal.valueOf(successes));
        BigDecimal actualFrom = accountRepository.findById(from.getId()).orElseThrow().getBalance();
        BigDecimal actualTo = accountRepository.findById(to.getId()).orElseThrow().getBalance();
        List<Transaction> outs = transactionRepository.findByAccountId(from.getId()).stream()
                .filter(t -> t.getType() == TransactionType.TRANSFER_OUT).toList();
        BigDecimal ledgerOut = outs.stream().map(Transaction::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);

        List<String> problems = new ArrayList<>();
        if (successes > 1) problems.add(successes + " transfers of 80 succeeded from a balance of 100");
        if (errors.get() > 0) problems.add(errors.get() + " unexpected errors");
        if (actualFrom.compareTo(expectedFrom) != 0) problems.add("source=" + actualFrom + " expected " + expectedFrom);
        if (actualTo.compareTo(expectedTo) != 0) problems.add("dest=" + actualTo + " expected " + expectedTo);
        if (ledgerOut.compareTo(START.subtract(actualFrom)) != 0) {
            problems.add("ledger says " + ledgerOut + " left the source, balance moved " + START.subtract(actualFrom));
        }
        return problems.isEmpty() ? null : "round " + round + ": " + String.join("; ", problems);
    }
}
