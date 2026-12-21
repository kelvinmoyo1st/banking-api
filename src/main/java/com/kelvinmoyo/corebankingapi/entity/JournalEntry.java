package com.kelvinmoyo.corebankingapi.entity;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Entity
@Table(name = "journal_entries")
public class JournalEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private TransactionType type;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @OneToMany(mappedBy = "journalEntry", cascade = CascadeType.ALL)
    private List<LedgerLine> lines = new ArrayList<>();

    protected JournalEntry() {
    }

    public JournalEntry(TransactionType type) {
        this.type = type;
        this.createdAt = Instant.now();
    }

    public void debit(Account account, BigDecimal amount) { add(LedgerSide.DEBIT, account, amount); }
    public void credit(Account account, BigDecimal amount) { add(LedgerSide.CREDIT, account, amount); }
    public void debitCash(BigDecimal amount) { add(LedgerSide.DEBIT, null, amount); }
    public void creditCash(BigDecimal amount) { add(LedgerSide.CREDIT, null, amount); }

    private void add(LedgerSide side, Account account, BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("Ledger amounts must be positive");
        }
        lines.add(new LedgerLine(this, account, side, amount));
    }

    // The core double-entry rule: at least two lines, total debits == total credits.
    public void assertBalanced() {
        if (lines.size() < 2) {
            throw new IllegalStateException("A journal entry needs at least two lines");
        }
        BigDecimal debits = sum(LedgerSide.DEBIT);
        BigDecimal credits = sum(LedgerSide.CREDIT);
        if (debits.compareTo(credits) != 0) {
            throw new IllegalStateException("Unbalanced journal entry: debits " + debits + " != credits " + credits);
        }
    }

    private BigDecimal sum(LedgerSide side) {
        return lines.stream().filter(l -> l.getSide() == side)
                .map(LedgerLine::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public Long getId() { return id; }
    public TransactionType getType() { return type; }
    public Instant getCreatedAt() { return createdAt; }
    public List<LedgerLine> getLines() { return Collections.unmodifiableList(lines); }
}
