package com.kelvinmoyo.corebankingapi;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;

// Proves Flyway owns the schema: V1 is recorded as successfully applied (or baselined on
// an existing database).
@SpringBootTest
class SchemaMigrationTest {

    @Autowired JdbcTemplate jdbc;

    @Test
    void baselineMigrationIsRecordedAsSuccessful() {
        Integer n = jdbc.queryForObject(
                "select count(*) from flyway_schema_history where version = '1' and success", Integer.class);
        assertEquals(1, n);
    }
}
