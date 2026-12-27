package com.kelvinmoyo.corebankingapi;

import com.kelvinmoyo.corebankingapi.entity.Account;
import com.kelvinmoyo.corebankingapi.entity.AccountType;
import com.kelvinmoyo.corebankingapi.entity.Customer;
import com.kelvinmoyo.corebankingapi.repository.AccountRepository;
import com.kelvinmoyo.corebankingapi.repository.CustomerRepository;
import com.kelvinmoyo.corebankingapi.security.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

// Not @Transactional: audit rows commit independently. Low limits keep the numbers small.
@SpringBootTest(properties = {"banking.limits.per-transaction=60.00", "banking.limits.daily-outgoing=100.00"})
@AutoConfigureMockMvc
class AccountStatusIntegrationTest {

    @Autowired MockMvc mockMvc;
    @Autowired JwtService jwtService;
    @Autowired CustomerRepository customerRepository;
    @Autowired AccountRepository accountRepository;
    @Autowired LedgerTestCleaner ledgerTestCleaner;
    @Autowired JdbcTemplate jdbc;

    private Long customerId;
    private Long accountId;
    private String email;
    private String adminEmail;
    private String token;
    private String adminToken;

    private void fixture(String balance) {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        email = "sta-" + tag + "@test.com";
        adminEmail = "adm-" + tag + "@test.com";
        Customer c = customerRepository.save(new Customer("Sta", "Tus", email, "unused-hash"));
        Account a = accountRepository.save(new Account("ACC-ST" + tag, c, AccountType.CHECKING, new BigDecimal(balance)));
        customerId = c.getId();
        accountId = a.getId();
        token = jwtService.generateToken(email, "CUSTOMER");
        adminToken = jwtService.generateToken(adminEmail, "ADMIN");
    }

    @AfterEach
    void cleanUp() {
        ledgerTestCleaner.deleteJournalsTouching(accountId == null ? List.of() : List.of(accountId));
        ledgerTestCleaner.purgeAuditEventsForTestActors();
        if (accountId != null) {
            jdbc.update("delete from transactions where account_id = ?", accountId);
            accountRepository.deleteById(accountId);
        }
        if (customerId != null) customerRepository.deleteById(customerId);
    }

    private int money(String path, String amount) throws Exception {
        return mockMvc.perform(post(path)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":" + accountId + ",\"amount\":" + amount + "}"))
                .andReturn().getResponse().getStatus();
    }

    private int setStatus(String status, String bearer) throws Exception {
        return mockMvc.perform(patch("/accounts/admin/{id}/status", accountId)
                        .header("Authorization", "Bearer " + bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"" + status + "\"}"))
                .andReturn().getResponse().getStatus();
    }

    private BigDecimal balance() {
        return jdbc.queryForObject("select balance from accounts where id = ?", BigDecimal.class, accountId);
    }

    @Test
    void frozenAccountBlocksWithdrawalsButAcceptsDeposits() throws Exception {
        fixture("100.00");
        assertEquals(200, setStatus("FROZEN", adminToken));
        assertEquals(422, money("/accounts/withdraw", "10.00"));
        assertEquals(201, money("/accounts/deposit", "10.00"));
        assertEquals(0, balance().compareTo(new BigDecimal("110.00")));
    }

    @Test
    void closingNeedsZeroBalanceAndIsPermanent() throws Exception {
        fixture("10.00");
        assertEquals(422, setStatus("CLOSED", adminToken));
        assertEquals(201, money("/accounts/withdraw", "10.00"));
        assertEquals(200, setStatus("CLOSED", adminToken));
        assertEquals(422, money("/accounts/deposit", "5.00"));
        assertEquals(422, setStatus("ACTIVE", adminToken));
    }

    @Test
    void customerCannotChangeStatus() throws Exception {
        fixture("10.00");
        assertEquals(403, setStatus("FROZEN", token));
        assertEquals("ACTIVE", jdbc.queryForObject("select status from accounts where id = ?", String.class, accountId));
    }

    @Test
    void overPerTransactionLimitIsRejected() throws Exception {
        fixture("500.00");
        assertEquals(422, money("/accounts/withdraw", "60.01"));
        assertEquals(201, money("/accounts/withdraw", "60.00"));
    }

    @Test
    void dailyLimitCountsPriorWithdrawals() throws Exception {
        fixture("500.00");
        assertEquals(201, money("/accounts/withdraw", "60.00"));
        assertEquals(422, money("/accounts/withdraw", "50.00"));
        assertEquals(201, money("/accounts/withdraw", "40.00"));
    }

    @Test
    void statusChangeIsAudited() throws Exception {
        fixture("0.00");
        assertEquals(200, setStatus("FROZEN", adminToken));
        Integer n = jdbc.queryForObject(
                "select count(*) from audit_events where actor = ? and action = 'ACCOUNT_STATUS_CHANGE' "
                        + "and outcome = 'SUCCESS' and detail = 'from=ACTIVE to=FROZEN'", Integer.class, adminEmail);
        assertEquals(1, n);
    }
}
