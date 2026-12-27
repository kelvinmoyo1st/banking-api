package com.kelvinmoyo.corebankingapi;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// NOT @Transactional: audit rows are committed independently and we must see what survives.
@SpringBootTest
@AutoConfigureMockMvc
class RegistrationAuditTest {

    private static final String PASSWORD = "Reg-Secret-Pass-1";

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired LedgerTestCleaner cleaner;

    private String email = "reg-" + UUID.randomUUID().toString().substring(0, 8) + "@test.com";

    @AfterEach
    void cleanUp() {
        cleaner.purgeAuditEventsForTestActors();
        jdbc.update("delete from customers where email = ?", email);
    }

    private String json() {
        return "{\"firstName\":\"Reg\",\"lastName\":\"Test\",\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}";
    }

    private int count(String outcome) {
        return jdbc.queryForObject(
                "select count(*) from audit_events where actor = ? and action = 'REGISTRATION' and outcome = ?",
                Integer.class, email, outcome);
    }

    @Test
    void successfulRegistrationWritesOneSuccessRow() throws Exception {
        mockMvc.perform(post("/customers").contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isCreated());

        assertEquals(1, count("SUCCESS"));
        assertEquals(0, count("FAILURE"));
    }

    @Test
    void duplicateRegistrationWritesFailureRowAndNoSecondSuccess() throws Exception {
        mockMvc.perform(post("/customers").contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/customers").contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isConflict());

        assertEquals(1, count("SUCCESS"));
        assertEquals(1, count("FAILURE"), "failure row must survive the rolled-back attempt");
    }

    @Test
    void passwordNeverAppearsInTheAuditTable() throws Exception {
        mockMvc.perform(post("/customers").contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isCreated());

        Integer leaked = jdbc.queryForObject(
                "select count(*) from audit_events where detail like '%Reg-Secret%' or actor like '%Reg-Secret%'",
                Integer.class);
        assertEquals(0, leaked);
    }
}
