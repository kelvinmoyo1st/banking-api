package com.kelvinmoyo.corebankingapi.service;

import com.kelvinmoyo.corebankingapi.entity.Account;
import com.kelvinmoyo.corebankingapi.entity.AccountStatus;
import com.kelvinmoyo.corebankingapi.entity.TransactionType;
import com.kelvinmoyo.corebankingapi.exception.OperationNotAllowedException;
import com.kelvinmoyo.corebankingapi.repository.TransactionRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

// All status and limit rules in one place. Call it only while holding the account's row lock,
// so the rolling-24h sum cannot be raced by a concurrent debit.
@Component
public class AccountPolicy {

    private final TransactionRepository transactionRepository;
    private final BigDecimal perTransactionLimit;
    private final BigDecimal dailyOutgoingLimit;

    public AccountPolicy(TransactionRepository transactionRepository,
                         @Value("${banking.limits.per-transaction:10000.00}") BigDecimal perTransactionLimit,
                         @Value("${banking.limits.daily-outgoing:50000.00}") BigDecimal dailyOutgoingLimit) {
        this.transactionRepository = transactionRepository;
        this.perTransactionLimit = perTransactionLimit;
        this.dailyOutgoingLimit = dailyOutgoingLimit;
    }

    public boolean acceptsCredits(Account account) {
        return account.getStatus() != AccountStatus.CLOSED;
    }

    public void checkCanCredit(Account account) {
        if (!acceptsCredits(account)) {
            throw new OperationNotAllowedException("Account is closed");
        }
    }

    public void checkCanDebit(Account account, BigDecimal amount) {
        if (account.getStatus() != AccountStatus.ACTIVE) {
            throw new OperationNotAllowedException("Account is " + account.getStatus().name().toLowerCase());
        }
        if (amount.compareTo(perTransactionLimit) > 0) {
            throw new OperationNotAllowedException("Amount exceeds the per-transaction limit of " + perTransactionLimit);
        }
        BigDecimal used = transactionRepository.sumSince(account.getId(),
                List.of(TransactionType.WITHDRAWAL, TransactionType.TRANSFER_OUT),
                Instant.now().minus(Duration.ofHours(24)));
        BigDecimal alreadyOut = used == null ? BigDecimal.ZERO : used;
        if (alreadyOut.add(amount).compareTo(dailyOutgoingLimit) > 0) {
            throw new OperationNotAllowedException("Amount exceeds the rolling 24-hour limit of " + dailyOutgoingLimit);
        }
    }
}
