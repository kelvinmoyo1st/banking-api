package com.kelvinmoyo.corebankingapi.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.kelvinmoyo.corebankingapi.dto.AccountCreationRequest;
import com.kelvinmoyo.corebankingapi.dto.AccountMapper;
import com.kelvinmoyo.corebankingapi.dto.AccountResponse;
import com.kelvinmoyo.corebankingapi.dto.TransactionMapper;
import com.kelvinmoyo.corebankingapi.dto.TransactionRequest;
import com.kelvinmoyo.corebankingapi.dto.TransactionResponse;
import com.kelvinmoyo.corebankingapi.dto.TransferRequest;
import com.kelvinmoyo.corebankingapi.entity.Account;
import com.kelvinmoyo.corebankingapi.entity.Customer;
import com.kelvinmoyo.corebankingapi.entity.IdempotencyKey;
import com.kelvinmoyo.corebankingapi.entity.Transaction;
import com.kelvinmoyo.corebankingapi.entity.AccountStatus;
import com.kelvinmoyo.corebankingapi.entity.AuditAction;
import com.kelvinmoyo.corebankingapi.entity.TransactionType;
import com.kelvinmoyo.corebankingapi.exception.AccountNotFoundException;
import com.kelvinmoyo.corebankingapi.exception.CustomerNotFoundException;
import com.kelvinmoyo.corebankingapi.exception.InsufficientFundsException;
import com.kelvinmoyo.corebankingapi.exception.InvalidTransferException;
import com.kelvinmoyo.corebankingapi.exception.OperationNotAllowedException;
import com.kelvinmoyo.corebankingapi.repository.AccountRepository;
import com.kelvinmoyo.corebankingapi.repository.CustomerRepository;
import com.kelvinmoyo.corebankingapi.repository.IdempotencyKeyRepository;
import com.kelvinmoyo.corebankingapi.repository.TransactionRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Service
public class AccountService {

    private final AccountRepository accountRepository;
    private final CustomerRepository customerRepository;
    private final TransactionRepository transactionRepository;
    private final AccountMapper accountMapper;
    private final TransactionMapper transactionMapper;
    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final LedgerService ledgerService;
    private final AuditService auditService;
    private final AccountPolicy accountPolicy;
    private final ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    public AccountService(AccountRepository accountRepository,
                          CustomerRepository customerRepository,
                          TransactionRepository transactionRepository,
                          AccountMapper accountMapper,
                          TransactionMapper transactionMapper,
                          IdempotencyKeyRepository idempotencyKeyRepository,
                          LedgerService ledgerService,
                          AuditService auditService,
                          AccountPolicy accountPolicy) {
        this.accountRepository = accountRepository;
        this.customerRepository = customerRepository;
        this.transactionRepository = transactionRepository;
        this.accountMapper = accountMapper;
        this.transactionMapper = transactionMapper;
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.ledgerService = ledgerService;
        this.auditService = auditService;
        this.accountPolicy = accountPolicy;
    }

    public AccountResponse createAccount(AccountCreationRequest request, String callerEmail) {
        Customer customer = customerRepository.findByEmail(callerEmail)
                .orElseThrow(() -> new CustomerNotFoundException(callerEmail));

        String accountNumber = generateAccountNumber();

        Account account = new Account(accountNumber, customer, request.getAccountType(), BigDecimal.ZERO);
        Account saved = accountRepository.save(account);

        return accountMapper.toResponse(saved);
    }

    public List<AccountResponse> getAllAccounts() {
        return accountRepository.findAll().stream()
                .map(accountMapper::toResponse)
                .toList();
    }

    @Transactional
    public TransactionResponse deposit(TransactionRequest request, String idempotencyKey, String callerEmail) {
        String scopedKey = scopeKey(callerEmail, idempotencyKey);
        TransactionResponse cached = checkIdempotency(scopedKey);
        if (cached != null) return cached;

        Account account = lockOwnedAccount(request.getAccountId(), callerEmail);
        accountPolicy.checkCanCredit(account);

        BigDecimal newBalance = account.getBalance().add(request.getAmount());
        account.setBalance(newBalance);
        accountRepository.save(account);

        Transaction transaction = new Transaction(account, TransactionType.DEPOSIT, request.getAmount(), newBalance);
        ledgerService.postDeposit(account, request.getAmount());
        auditService.recordSuccess(callerEmail, AuditAction.DEPOSIT, "ACCOUNT", account.getId(), "amount=" + request.getAmount());
        Transaction saved = transactionRepository.save(transaction);

        TransactionResponse response = transactionMapper.toResponse(saved);
        return storeIdempotency(scopedKey, response);
    }

    @Transactional
    public TransactionResponse withdraw(TransactionRequest request, String idempotencyKey, String callerEmail) {
        String scopedKey = scopeKey(callerEmail, idempotencyKey);
        TransactionResponse cached = checkIdempotency(scopedKey);
        if (cached != null) return cached;

        Account account = lockOwnedAccount(request.getAccountId(), callerEmail);
        accountPolicy.checkCanDebit(account, request.getAmount());

        if (account.getBalance().compareTo(request.getAmount()) < 0) {
            throw new InsufficientFundsException(request.getAccountId(), request.getAmount(), account.getBalance());
        }

        BigDecimal newBalance = account.getBalance().subtract(request.getAmount());
        account.setBalance(newBalance);
        accountRepository.save(account);

        Transaction transaction = new Transaction(account, TransactionType.WITHDRAWAL, request.getAmount(), newBalance);
        ledgerService.postWithdrawal(account, request.getAmount());
        auditService.recordSuccess(callerEmail, AuditAction.WITHDRAWAL, "ACCOUNT", account.getId(), "amount=" + request.getAmount());
        Transaction saved = transactionRepository.save(transaction);

        TransactionResponse response = transactionMapper.toResponse(saved);
        return storeIdempotency(scopedKey, response);
    }

    // D3: both account rows are locked (SELECT ... FOR UPDATE), lower ID first, so the
    // read-modify-write on balances is serialised and opposite transfers cannot deadlock.
    @Transactional
    public TransactionResponse transfer(TransferRequest request, String idempotencyKey, String callerEmail) {
        String scopedKey = scopeKey(callerEmail, idempotencyKey);
        TransactionResponse cached = checkIdempotency(scopedKey);
        if (cached != null) return cached;

        if (request.getFromAccountId().equals(request.getToAccountId())) {
            throw new InvalidTransferException("Cannot transfer to the same account");
        }

        Long fromId = request.getFromAccountId();
        Long toId = request.getToAccountId();
        Long firstId = Math.min(fromId, toId);
        Long secondId = Math.max(fromId, toId);
        Account first = lockAccount(firstId);
        Account second = lockAccount(secondId);
        Account from = fromId.equals(firstId) ? first : second;
        Account to = fromId.equals(firstId) ? second : first;
        if (!from.getCustomer().getEmail().equals(callerEmail)) {
            throw new AccountNotFoundException(fromId);
        }

        BigDecimal amount = request.getAmount();
        if (!accountPolicy.acceptsCredits(to)) {
            throw new AccountNotFoundException(toId);
        }
        accountPolicy.checkCanDebit(from, amount);
        if (from.getBalance().compareTo(amount) < 0) {
            throw new InsufficientFundsException(from.getId(), amount, from.getBalance());
        }

        BigDecimal fromNewBalance = from.getBalance().subtract(amount);
        BigDecimal toNewBalance = to.getBalance().add(amount);
        from.setBalance(fromNewBalance);
        to.setBalance(toNewBalance);
        accountRepository.save(from);
        accountRepository.save(to);

        Transaction debit = transactionRepository.save(
                new Transaction(from, TransactionType.TRANSFER_OUT, amount, fromNewBalance));
        transactionRepository.save(
                new Transaction(to, TransactionType.TRANSFER_IN, amount, toNewBalance));

        ledgerService.postTransfer(from, to, amount);
        auditService.recordSuccess(callerEmail, AuditAction.TRANSFER, "ACCOUNT", from.getId(), "to=" + to.getId() + " amount=" + amount);
        return storeIdempotency(scopedKey, transactionMapper.toResponse(debit));
    }

    @Transactional
    public AccountResponse changeStatus(Long accountId, AccountStatus newStatus, String adminEmail) {
        Account account = lockAccount(accountId);
        AccountStatus old = account.getStatus();
        if (old == AccountStatus.CLOSED) {
            throw new OperationNotAllowedException("Closed accounts cannot be changed");
        }
        if (newStatus == AccountStatus.CLOSED && account.getBalance().signum() != 0) {
            throw new OperationNotAllowedException("Balance must be zero to close an account");
        }
        account.setStatus(newStatus);
        accountRepository.save(account);
        auditService.recordSuccess(adminEmail, AuditAction.ACCOUNT_STATUS_CHANGE, "ACCOUNT", account.getId(),
                "from=" + old + " to=" + newStatus);
        return accountMapper.toResponse(account);
    }

    // Takes a row lock held until the surrounding transaction commits or rolls back.
    private Account lockAccount(Long accountId) {
        return accountRepository.findByIdForUpdate(accountId)
                .orElseThrow(() -> new AccountNotFoundException(accountId));
    }

    // Locks the row FIRST (a plain read would cache stale state), then checks ownership.
    // Ownership check: a non-owner gets the same "not found" as a missing account,
    // so the API never confirms that someone else's account ID exists.
    private Account lockOwnedAccount(Long accountId, String callerEmail) {
        Account account = accountRepository.findByIdForUpdate(accountId)
                .orElseThrow(() -> new AccountNotFoundException(accountId));
        if (!account.getCustomer().getEmail().equals(callerEmail)) {
            throw new AccountNotFoundException(accountId);
        }
        return account;
    }

    // Idempotency keys are scoped per caller so one customer can never replay
    // (and read) another customer's cached response.
    private String scopeKey(String callerEmail, String idempotencyKey) {
        return idempotencyKey == null ? null : callerEmail + ":" + idempotencyKey;
    }

    private TransactionResponse checkIdempotency(String idempotencyKey) {
        if (idempotencyKey == null) return null;
        return idempotencyKeyRepository.findByIdempotencyKey(idempotencyKey)
                .map(k -> deserialize(k.getResponseBody()))
                .orElse(null);
    }

    private TransactionResponse storeIdempotency(String idempotencyKey, TransactionResponse response) {
        if (idempotencyKey == null) return response;
        try {
            idempotencyKeyRepository.save(new IdempotencyKey(idempotencyKey, serialize(response)));
            return response;
        } catch (DataIntegrityViolationException e) {
            return idempotencyKeyRepository.findByIdempotencyKey(idempotencyKey)
                    .map(k -> deserialize(k.getResponseBody()))
                    .orElse(response);
        }
    }

    private String serialize(TransactionResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (Exception e) {
            throw new RuntimeException("Failed to serialize idempotent response", e);
        }
    }

    private TransactionResponse deserialize(String json) {
        try {
            return objectMapper.readValue(json, TransactionResponse.class);
        } catch (Exception e) {
            throw new RuntimeException("Failed to deserialize idempotent response", e);
        }
    }

    private String generateAccountNumber() {
        return "ACC-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }
}
