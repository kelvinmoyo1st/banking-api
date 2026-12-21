package com.kelvinmoyo.corebankingapi;

import com.kelvinmoyo.corebankingapi.dto.TransferRequest;
import com.kelvinmoyo.corebankingapi.entity.Account;
import com.kelvinmoyo.corebankingapi.entity.AccountType;
import com.kelvinmoyo.corebankingapi.entity.Customer;
import com.kelvinmoyo.corebankingapi.entity.Transaction;
import com.kelvinmoyo.corebankingapi.entity.TransactionType;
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
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.fail;

// Opposite-direction transfers (A->B and B->A) at the same time. Without a global lock
// order this deadlocks. Not @Transactional: threads need committed data.
@SpringBootTest
class TransferDeadlockTest {

    private static final int THREADS = 8;
    private static final int TRANSFERS_PER_THREAD = 25;
    private static final BigDecimal START = new BigDecimal("10000.00");
    private static final BigDecimal AMOUNT = new BigDecimal("1.00");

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
    void oppositeDirectionTransfersMustNotDeadlock() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        String emailA = "race-" + tag + "-a@test.com";
        String emailB = "race-" + tag + "-b@test.com";
        Customer custA = customerRepository.save(new Customer("Dead", "A", emailA, "unused-hash"));
        Customer custB = customerRepository.save(new Customer("Dead", "B", emailB, "unused-hash"));
        customerIds.add(custA.getId());
        customerIds.add(custB.getId());
        Account accA = accountRepository.save(new Account("ACC-DA" + tag, custA, AccountType.CHECKING, START));
        Account accB = accountRepository.save(new Account("ACC-DB" + tag, custB, AccountType.CHECKING, START));
        accountIds.add(accA.getId());
        accountIds.add(accB.getId());

        AtomicInteger ok = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        AtomicReference<String> firstError = new AtomicReference<>();
        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch go = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                boolean aToB = i % 2 == 0;
                Callable<Object> task = () -> {
                    TransferRequest req = new TransferRequest();
                    req.setFromAccountId(aToB ? accA.getId() : accB.getId());
                    req.setToAccountId(aToB ? accB.getId() : accA.getId());
                    req.setAmount(AMOUNT);
                    String caller = aToB ? emailA : emailB;
                    ready.countDown();
                    go.await();
                    for (int n = 0; n < TRANSFERS_PER_THREAD; n++) {
                        try {
                            accountService.transfer(req, null, caller);
                            ok.incrementAndGet();
                        } catch (Exception e) {
                            failed.incrementAndGet();
                            firstError.compareAndSet(null, e.getClass().getSimpleName());
                        }
                    }
                    return null;
                };
                futures.add(pool.submit(task));
            }
            ready.await();
            go.countDown();
            for (Future<Object> f : futures) f.get(120, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        BigDecimal balA = accountRepository.findById(accA.getId()).orElseThrow().getBalance();
        BigDecimal balB = accountRepository.findById(accB.getId()).orElseThrow().getBalance();
        BigDecimal expectedA = START.subtract(sum(accA.getId(), TransactionType.TRANSFER_OUT))
                .add(sum(accA.getId(), TransactionType.TRANSFER_IN));
        BigDecimal expectedB = START.subtract(sum(accB.getId(), TransactionType.TRANSFER_OUT))
                .add(sum(accB.getId(), TransactionType.TRANSFER_IN));

        List<String> problems = new ArrayList<>();
        int expectedOps = THREADS * TRANSFERS_PER_THREAD;
        if (failed.get() > 0) problems.add(failed.get() + " failed transfers, first error: " + firstError.get());
        if (ok.get() != expectedOps) problems.add(ok.get() + " successes, expected " + expectedOps);
        if (balA.add(balB).compareTo(START.multiply(BigDecimal.valueOf(2))) != 0) {
            problems.add("total money " + balA.add(balB) + " expected " + START.multiply(BigDecimal.valueOf(2)));
        }
        if (balA.compareTo(expectedA) != 0) problems.add("A=" + balA + " but ledger implies " + expectedA);
        if (balB.compareTo(expectedB) != 0) problems.add("B=" + balB + " but ledger implies " + expectedB);
        if (!problems.isEmpty()) fail(String.join("; ", problems));
    }

    private BigDecimal sum(Long accountId, TransactionType type) {
        return transactionRepository.findByAccountId(accountId).stream()
                .filter(t -> t.getType() == type)
                .map(Transaction::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
