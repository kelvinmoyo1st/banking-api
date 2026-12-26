package com.kelvinmoyo.corebankingapi;

import com.kelvinmoyo.corebankingapi.dto.LoginRequest;
import com.kelvinmoyo.corebankingapi.dto.TransactionRequest;
import com.kelvinmoyo.corebankingapi.entity.Account;
import com.kelvinmoyo.corebankingapi.entity.AccountType;
import com.kelvinmoyo.corebankingapi.entity.Customer;
import com.kelvinmoyo.corebankingapi.exception.InvalidCredentialsException;
import com.kelvinmoyo.corebankingapi.repository.AccountRepository;
import com.kelvinmoyo.corebankingapi.repository.CustomerRepository;
import com.kelvinmoyo.corebankingapi.security.JwtService;
import com.kelvinmoyo.corebankingapi.service.AccountService;
import com.kelvinmoyo.corebankingapi.service.AuthService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// NOT @Transactional: audit rows are committed by REQUIRES_NEW, and the point is to see what
// really survives a rollback.
@SpringBootTest
@AutoConfigureMockMvc
class AuditIntegrationTest {

    @Autowired MockMvc mockMvc;
    @Autowired AccountService accountService;
    @Autowired AuthService authService;
    @Autowired JwtService jwtService;
    @Autowired CustomerRepository customerRepository;
    @Autowired AccountRepository accountRepository;
    @Autowired LedgerTestCleaner ledgerTestCleaner;
    @Autowired JdbcTemplate jdbc;

    private Long customerId;
    private Long accountId;
    private String email;

    private void fixture(String balance) {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        email = "aud-" + tag + "@test.com";
        Customer c = customerRepository.save(new Customer("Aud", "It", email, "unused-hash"));
        Account a = accountRepository.save(new Account("ACC-AU" + tag, c, AccountType.CHECKING, new BigDecimal(balance)));
        customerId = c.getId();
        accountId = a.getId();
    }

    @AfterEach
    void cleanUp() {
        ledgerTestCleaner.deleteJournalsTouching(accountId == null ? java.util.List.of() : java.util.List.of(accountId));
        ledgerTestCleaner.purgeAuditEventsForTestActors();
        if (accountId != null) {
            jdbc.update("delete from transactions where account_id = ?", accountId);
            accountRepository.deleteById(accountId);
        }
        if (customerId != null) customerRepository.deleteById(customerId);
    }

    private int auditCount(String actor, String action, String outcome) {
        return jdbc.queryForObject(
                "select count(*) from audit_events where actor = ? and action = ? and outcome = ?",
                Integer.class, actor, action, outcome);
    }

    private String body(String amount) {
        return "{\"accountId\":" + accountId + ",\"amount\":" + amount + "}";
    }

    @Test
    void successfulDepositWritesOneSuccessAuditRow() {
        fixture("0.00");
        TransactionRequest r = new TransactionRequest();
        r.setAccountId(accountId);
        r.setAmount(new BigDecimal("10.00"));
        accountService.deposit(r, null, email);

        assertEquals(1, auditCount(email, "DEPOSIT", "SUCCESS"));
    }

    @Test
    void rejectedWithdrawalIsAuditedAsFailureAndLeavesNoSuccessOrMoneyRows() throws Exception {
        fixture("0.00");
        String token = jwtService.generateToken(email, "CUSTOMER");

        mockMvc.perform(post("/accounts/withdraw")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("80.00")))
                .andExpect(status().isConflict());

        assertEquals(1, auditCount(email, "WITHDRAWAL", "FAILURE"), "failure row must survive the rollback");
        assertEquals(0, auditCount(email, "WITHDRAWAL", "SUCCESS"), "no success row for a rolled-back action");
        assertEquals(0, jdbc.queryForObject("select count(*) from transactions where account_id = ?", Integer.class, accountId));
        String detail = jdbc.queryForObject(
                "select detail from audit_events where actor = ? and action = 'WITHDRAWAL'", String.class, email);
        assertEquals("InsufficientFundsException", detail);
    }

    @Test
    void failedLoginIsAuditedWithoutThePassword() {
        String actor = "nobody-" + UUID.randomUUID().toString().substring(0, 8) + "@test.com";
        assertThrows(InvalidCredentialsException.class,
                () -> authService.login(new LoginRequest(actor, "SuperSecret-Password-1")));

        assertEquals(1, auditCount(actor, "LOGIN", "FAILURE"));
        Integer leaked = jdbc.queryForObject(
                "select count(*) from audit_events where detail like '%SuperSecret%' or actor like '%SuperSecret%'", Integer.class);
        assertEquals(0, leaked);
    }

    @Test
    void auditRowsAreAppendOnly() {
        fixture("0.00");
        authService_failedLogin();
        DataAccessException e = assertThrows(DataAccessException.class,
                () -> jdbc.update("update audit_events set outcome = 'SUCCESS' where actor like 'aud-%'"));
        assertTrue(e.getMessage().contains("append-only"), e.getMessage());
    }

    private void authService_failedLogin() {
        assertThrows(InvalidCredentialsException.class,
                () -> authService.login(new LoginRequest(email, "wrong-password-1")));
    }
}
