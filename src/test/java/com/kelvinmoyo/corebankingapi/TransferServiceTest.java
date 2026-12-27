package com.kelvinmoyo.corebankingapi;

import com.kelvinmoyo.corebankingapi.dto.AccountMapper;
import com.kelvinmoyo.corebankingapi.dto.TransactionMapper;
import com.kelvinmoyo.corebankingapi.dto.TransactionResponse;
import com.kelvinmoyo.corebankingapi.dto.TransferRequest;
import com.kelvinmoyo.corebankingapi.entity.Account;
import com.kelvinmoyo.corebankingapi.entity.AccountType;
import com.kelvinmoyo.corebankingapi.entity.Customer;
import com.kelvinmoyo.corebankingapi.entity.Transaction;
import com.kelvinmoyo.corebankingapi.entity.TransactionType;
import com.kelvinmoyo.corebankingapi.exception.AccountNotFoundException;
import com.kelvinmoyo.corebankingapi.exception.InsufficientFundsException;
import com.kelvinmoyo.corebankingapi.exception.InvalidTransferException;
import com.kelvinmoyo.corebankingapi.exception.OperationNotAllowedException;
import com.kelvinmoyo.corebankingapi.repository.AccountRepository;
import com.kelvinmoyo.corebankingapi.repository.CustomerRepository;
import com.kelvinmoyo.corebankingapi.repository.IdempotencyKeyRepository;
import com.kelvinmoyo.corebankingapi.repository.TransactionRepository;
import com.kelvinmoyo.corebankingapi.service.AccountService;
import com.kelvinmoyo.corebankingapi.service.AccountPolicy;
import com.kelvinmoyo.corebankingapi.service.AuditService;
import com.kelvinmoyo.corebankingapi.service.LedgerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TransferServiceTest {

    private static final String OWNER = "owner@test.com";

    @Mock AccountRepository accountRepository;
    @Mock CustomerRepository customerRepository;
    @Mock TransactionRepository transactionRepository;
    @Mock AccountMapper accountMapper;
    @Mock TransactionMapper transactionMapper;
    @Mock IdempotencyKeyRepository idempotencyKeyRepository;
    @Mock LedgerService ledgerService;
    @Mock AuditService auditService;
    @Mock AccountPolicy accountPolicy;

    AccountService service;
    Account from;
    Account to;

    @BeforeEach
    void setUp() {
        service = new AccountService(accountRepository, customerRepository, transactionRepository,
                accountMapper, transactionMapper, idempotencyKeyRepository, ledgerService, auditService, accountPolicy);

        Customer owner = mock(Customer.class);
        when(owner.getEmail()).thenReturn(OWNER);
        Customer other = mock(Customer.class);
        when(other.getEmail()).thenReturn("other@test.com");

        from = account(1L, owner, "100.00");
        to = account(2L, other, "50.00");

        when(accountRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(from));
        when(accountRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(to));
        when(accountRepository.save(any(Account.class))).thenAnswer(i -> i.getArgument(0));
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(i -> i.getArgument(0));
        when(transactionMapper.toResponse(any(Transaction.class))).thenReturn(new TransactionResponse());
        when(accountPolicy.acceptsCredits(any(Account.class))).thenReturn(true);
    }

    private Account account(long id, Customer customer, String balance) {
        Account a = new Account("ACC-" + id, customer, AccountType.CHECKING, new BigDecimal(balance));
        ReflectionTestUtils.setField(a, "id", id);
        return a;
    }

    private TransferRequest request(long fromId, long toId, String amount) {
        TransferRequest r = new TransferRequest();
        r.setFromAccountId(fromId);
        r.setToAccountId(toId);
        r.setAmount(new BigDecimal(amount));
        return r;
    }

    @Test
    void transfer_movesMoneyAndWritesTwoLedgerRows() {
        service.transfer(request(1L, 2L, "30.00"), null, OWNER);

        assertEquals(new BigDecimal("70.00"), from.getBalance());
        assertEquals(new BigDecimal("80.00"), to.getBalance());

        ArgumentCaptor<Transaction> captor = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionRepository, times(2)).save(captor.capture());
        assertEquals(TransactionType.TRANSFER_OUT, captor.getAllValues().get(0).getType());
        assertEquals(TransactionType.TRANSFER_IN, captor.getAllValues().get(1).getType());
        assertEquals(new BigDecimal("70.00"), captor.getAllValues().get(0).getBalanceAfter());
        assertEquals(new BigDecimal("80.00"), captor.getAllValues().get(1).getBalanceAfter());
    }

    @Test
    void transfer_insufficientFunds_changesNothing() {
        assertThrows(InsufficientFundsException.class,
                () -> service.transfer(request(1L, 2L, "100.01"), null, OWNER));

        assertEquals(new BigDecimal("100.00"), from.getBalance());
        assertEquals(new BigDecimal("50.00"), to.getBalance());
        verify(transactionRepository, never()).save(any(Transaction.class));
    }

    @Test
    void transfer_fromAccountOwnedBySomeoneElse_looksLikeNotFound() {
        assertThrows(AccountNotFoundException.class,
                () -> service.transfer(request(1L, 2L, "10.00"), null, "intruder@test.com"));

        assertEquals(new BigDecimal("100.00"), from.getBalance());
        verify(transactionRepository, never()).save(any(Transaction.class));
    }

    @Test
    void transfer_toSameAccount_isRejected() {
        assertThrows(InvalidTransferException.class,
                () -> service.transfer(request(1L, 1L, "10.00"), null, OWNER));

        verify(transactionRepository, never()).save(any(Transaction.class));
    }

    @Test
    void transfer_unknownDestination_changesNothing() {
        when(accountRepository.findByIdForUpdate(99L)).thenReturn(Optional.empty());

        assertThrows(AccountNotFoundException.class,
                () -> service.transfer(request(1L, 99L, "10.00"), null, OWNER));

        assertEquals(new BigDecimal("100.00"), from.getBalance());
        verify(transactionRepository, never()).save(any(Transaction.class));
    }

    @Test
    void transfer_locksLowerIdFirst_evenWhenSourceHasHigherId() {
        service.transfer(request(2L, 1L, "10.00"), null, "other@test.com");

        InOrder order = inOrder(accountRepository);
        order.verify(accountRepository).findByIdForUpdate(1L);
        order.verify(accountRepository).findByIdForUpdate(2L);
    }

    @Test
    void transfer_postsOneJournalEntry() {
        service.transfer(request(1L, 2L, "30.00"), null, OWNER);

        verify(ledgerService).postTransfer(from, to, new BigDecimal("30.00"));
    }

    @Test
    void transfer_insufficientFunds_postsNothingToLedger() {
        assertThrows(InsufficientFundsException.class,
                () -> service.transfer(request(1L, 2L, "100.01"), null, OWNER));

        verify(ledgerService, never()).postTransfer(any(), any(), any());
    }

    @Test
    void transfer_toClosedAccount_looksLikeNotFound() {
        when(accountPolicy.acceptsCredits(to)).thenReturn(false);

        assertThrows(AccountNotFoundException.class,
                () -> service.transfer(request(1L, 2L, "10.00"), null, OWNER));

        assertEquals(new BigDecimal("100.00"), from.getBalance());
        verify(transactionRepository, never()).save(any(Transaction.class));
    }

    @Test
    void transfer_policyRejection_changesNothing() {
        doThrow(new OperationNotAllowedException("Account is frozen"))
                .when(accountPolicy).checkCanDebit(any(Account.class), any(BigDecimal.class));

        assertThrows(OperationNotAllowedException.class,
                () -> service.transfer(request(1L, 2L, "10.00"), null, OWNER));

        assertEquals(new BigDecimal("100.00"), from.getBalance());
        assertEquals(new BigDecimal("50.00"), to.getBalance());
        verify(transactionRepository, never()).save(any(Transaction.class));
    }
}
