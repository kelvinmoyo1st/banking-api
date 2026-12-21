package com.kelvinmoyo.corebankingapi;

import com.kelvinmoyo.corebankingapi.service.LedgerService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.IllegalTransactionStateException;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertThrows;

// Deliberately NOT @Transactional: proves the ledger refuses to post outside a transaction.
@SpringBootTest
class LedgerServiceTest {

    @Autowired LedgerService ledgerService;

    @Test
    void postingOutsideATransactionIsRefused() {
        assertThrows(IllegalTransactionStateException.class,
                () -> ledgerService.postDeposit(null, new BigDecimal("1.00")));
    }
}
