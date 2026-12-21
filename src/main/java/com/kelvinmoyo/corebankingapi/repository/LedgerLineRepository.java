package com.kelvinmoyo.corebankingapi.repository;

import com.kelvinmoyo.corebankingapi.entity.LedgerLine;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;

public interface LedgerLineRepository extends JpaRepository<LedgerLine, Long> {

    List<LedgerLine> findByAccountId(Long accountId);

    // Customer balance implied by the ledger: credits minus debits. Null if no lines.
    @Query("select sum(case when l.side = com.kelvinmoyo.corebankingapi.entity.LedgerSide.CREDIT "
            + "then l.amount else -l.amount end) from LedgerLine l where l.account.id = :accountId")
    BigDecimal netCredits(@Param("accountId") Long accountId);

    // Debits minus credits across every journal entry touching these accounts,
    // including the external-cash legs. Must be zero.
    @Query("select sum(case when l.side = com.kelvinmoyo.corebankingapi.entity.LedgerSide.DEBIT "
            + "then l.amount else -l.amount end) from LedgerLine l "
            + "where l.journalEntry.id in (select x.journalEntry.id from LedgerLine x where x.account.id in :ids)")
    BigDecimal imbalanceForJournalsTouching(@Param("ids") Collection<Long> ids);

    // Test cleanup only: find entries touching these accounts, then delete ALL their lines
    // (including the null-account cash legs) before the entries themselves.
    @Query("select distinct l.journalEntry.id from LedgerLine l where l.account.id in :ids")
    List<Long> journalIdsTouching(@Param("ids") Collection<Long> ids);

    @Modifying
    @Transactional
    @Query("delete from LedgerLine l where l.journalEntry.id in :entryIds")
    void deleteByJournalIds(@Param("entryIds") Collection<Long> entryIds);
}
