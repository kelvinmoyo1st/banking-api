package com.kelvinmoyo.corebankingapi.repository;

import com.kelvinmoyo.corebankingapi.entity.Transaction;
import com.kelvinmoyo.corebankingapi.entity.TransactionType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface TransactionRepository extends JpaRepository<Transaction, Long> {

    List<Transaction> findByAccountId(Long accountId);

    // Sum of the given transaction types since a point in time. Null when there are none.
    @Query("select sum(t.amount) from Transaction t "
            + "where t.account.id = :accountId and t.type in :types and t.createdAt >= :since")
    BigDecimal sumSince(@Param("accountId") Long accountId,
                        @Param("types") Collection<TransactionType> types,
                        @Param("since") Instant since);
}
