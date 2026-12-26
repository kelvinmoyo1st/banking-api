package com.kelvinmoyo.corebankingapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kelvinmoyo.corebankingapi.entity.Account;
import com.kelvinmoyo.corebankingapi.entity.AccountType;
import com.kelvinmoyo.corebankingapi.entity.Customer;
import com.kelvinmoyo.corebankingapi.repository.AccountRepository;
import com.kelvinmoyo.corebankingapi.repository.CustomerRepository;
import com.kelvinmoyo.corebankingapi.security.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class OwnershipIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private AccountRepository accountRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JwtService jwtService;

    private final ObjectMapper mapper = new ObjectMapper();

    @Autowired private LedgerTestCleaner ledgerTestCleaner;

    @AfterEach
    void purgeCommittedAuditRows() {
        ledgerTestCleaner.purgeAuditEventsForTestActors();
    }

    private Customer alice;
    private Customer bob;
    private String aliceToken;
    private String bobToken;
    private Long aliceAccountId;
    private Long bobAccountId;

    @BeforeEach
    void setUp() {
        alice = customerRepository.save(new Customer("Alice", "Owner", "alice-own@test.com", passwordEncoder.encode("password123")));
        bob = customerRepository.save(new Customer("Bob", "Other", "bob-own@test.com", passwordEncoder.encode("password123")));
        aliceToken = jwtService.generateToken(alice.getEmail(), "CUSTOMER");
        bobToken = jwtService.generateToken(bob.getEmail(), "CUSTOMER");
        aliceAccountId = accountRepository.save(new Account("ACC-OWNA0001", alice, AccountType.CHECKING, new BigDecimal("500.00"))).getId();
        bobAccountId = accountRepository.save(new Account("ACC-OWNB0001", bob, AccountType.CHECKING, BigDecimal.ZERO)).getId();
    }

    private String body(Long accountId, String amount) {
        return "{\"accountId\":" + accountId + ",\"amount\":" + amount + "}";
    }

    @Test
    void customerCannotWithdrawFromAnotherCustomersAccount() throws Exception {
        mockMvc.perform(post("/accounts/withdraw")
                        .header("Authorization", "Bearer " + bobToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(aliceAccountId, "100.00")))
                .andExpect(status().isNotFound());
        assertEquals(0, accountRepository.findById(aliceAccountId).orElseThrow()
                .getBalance().compareTo(new BigDecimal("500.00")));
    }

    @Test
    void customerCannotDepositIntoAnotherCustomersAccount() throws Exception {
        mockMvc.perform(post("/accounts/deposit")
                        .header("Authorization", "Bearer " + bobToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(aliceAccountId, "100.00")))
                .andExpect(status().isNotFound());
    }

    @Test
    void customerCannotReadAnotherCustomersHistory() throws Exception {
        mockMvc.perform(get("/accounts/" + aliceAccountId + "/transactions")
                        .header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void ownerAndAdminCanReadHistory() throws Exception {
        mockMvc.perform(get("/accounts/" + aliceAccountId + "/transactions")
                        .header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isOk());
        String adminToken = jwtService.generateToken("admin-own@test.com", "ADMIN");
        mockMvc.perform(get("/accounts/" + aliceAccountId + "/transactions")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
    }

    @Test
    void ownerCanStillWithdrawFromOwnAccount() throws Exception {
        mockMvc.perform(post("/accounts/withdraw")
                        .header("Authorization", "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(aliceAccountId, "100.00")))
                .andExpect(status().isCreated());
    }

    @Test
    void createdAccountBelongsToCallerNotARequestedCustomerId() throws Exception {
        // Even if a client smuggles in someone else's customerId, it is ignored.
        MvcResult result = mockMvc.perform(post("/accounts")
                        .header("Authorization", "Bearer " + bobToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":" + alice.getId() + ",\"accountType\":\"SAVINGS\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode node = mapper.readTree(result.getResponse().getContentAsString());
        assertEquals(bob.getId().longValue(), node.get("customerId").asLong());
    }

    @Test
    void idempotencyKeysAreScopedPerCaller() throws Exception {
        mockMvc.perform(post("/accounts/deposit")
                        .header("Authorization", "Bearer " + aliceToken)
                        .header("Idempotency-Key", "shared-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(aliceAccountId, "100.00")))
                .andExpect(status().isCreated());

        MvcResult bobResult = mockMvc.perform(post("/accounts/deposit")
                        .header("Authorization", "Bearer " + bobToken)
                        .header("Idempotency-Key", "shared-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(bobAccountId, "50.00")))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode node = mapper.readTree(bobResult.getResponse().getContentAsString());
        // If Alice's cached response had leaked, this would show her balance, not 50.00
        assertEquals(0, node.get("balanceAfter").decimalValue().compareTo(new BigDecimal("50.00")));
    }
}
