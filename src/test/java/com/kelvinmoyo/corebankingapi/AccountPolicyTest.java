package com.kelvinmoyo.corebankingapi;

import com.kelvinmoyo.corebankingapi.entity.Account;
import com.kelvinmoyo.corebankingapi.entity.AccountStatus;
import com.kelvinmoyo.corebankingapi.entity.AccountType;
import com.kelvinmoyo.corebankingapi.exception.OperationNotAllowedException;
import com.kelvinmoyo.corebankingapi.repository.TransactionRepository;
import com.kelvinmoyo.corebankingapi.service.AccountPolicy;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AccountPolicyTest {

    private final TransactionRepository repo = mock(TransactionRepository.class);
    private final AccountPolicy policy =
            new AccountPolicy(repo, new BigDecimal("1000.00"), new BigDecimal("2000.00"));

    private Account account(AccountStatus status) {
        Account a = new Account("ACC-P", null, AccountType.CHECKING, new BigDecimal("5000.00"));
        a.setStatus(status);
        return a;
    }

    private void alreadyOut(String amount) {
        when(repo.sumSince(any(), any(), any())).thenReturn(new BigDecimal(amount));
    }

    @Test
    void frozenAccountCannotDebit() {
        alreadyOut("0.00");
        OperationNotAllowedException e = assertThrows(OperationNotAllowedException.class,
                () -> policy.checkCanDebit(account(AccountStatus.FROZEN), new BigDecimal("1.00")));
        assertTrue(e.getMessage().contains("frozen"));
    }

    @Test
    void frozenAccountStillAcceptsCredits() {
        assertDoesNotThrow(() -> policy.checkCanCredit(account(AccountStatus.FROZEN)));
    }

    @Test
    void closedAccountRejectsDebitsAndCredits() {
        alreadyOut("0.00");
        Account closed = account(AccountStatus.CLOSED);
        assertThrows(OperationNotAllowedException.class, () -> policy.checkCanDebit(closed, new BigDecimal("1.00")));
        assertThrows(OperationNotAllowedException.class, () -> policy.checkCanCredit(closed));
    }

    @Test
    void overPerTransactionLimitIsRejected() {
        alreadyOut("0.00");
        assertThrows(OperationNotAllowedException.class,
                () -> policy.checkCanDebit(account(AccountStatus.ACTIVE), new BigDecimal("1000.01")));
    }

    @Test
    void rollingDailyLimitCountsPriorDebits() {
        alreadyOut("1500.00");
        assertThrows(OperationNotAllowedException.class,
                () -> policy.checkCanDebit(account(AccountStatus.ACTIVE), new BigDecimal("600.00")));
    }

    @Test
    void debitExactlyAtTheLimitsIsAllowed() {
        alreadyOut("1500.00");
        assertDoesNotThrow(() -> policy.checkCanDebit(account(AccountStatus.ACTIVE), new BigDecimal("500.00")));
    }
}
