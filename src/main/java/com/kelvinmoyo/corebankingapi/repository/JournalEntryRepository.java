package com.kelvinmoyo.corebankingapi.repository;

import com.kelvinmoyo.corebankingapi.entity.JournalEntry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;

public interface JournalEntryRepository extends JpaRepository<JournalEntry, Long> {

    // Test cleanup only.
    @Modifying
    @Transactional
    @Query("delete from JournalEntry j where j.id in :ids")
    void deleteByIds(@Param("ids") Collection<Long> ids);
}
