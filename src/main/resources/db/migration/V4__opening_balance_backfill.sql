-- For every account whose balance differs from what its ledger lines imply (accounts that
-- predate the ledger), post one opening entry for the difference. Uses type DEPOSIT.
DO $$
DECLARE
    r RECORD;
    eid bigint;
BEGIN
    FOR r IN
        SELECT a.id AS account_id,
               a.balance - COALESCE((SELECT SUM(CASE WHEN l.side = 'CREDIT' THEN l.amount ELSE -l.amount END)
                                     FROM ledger_lines l WHERE l.account_id = a.id), 0) AS opening
        FROM accounts a
    LOOP
        IF r.opening <> 0 THEN
            INSERT INTO journal_entries (created_at, type) VALUES (now(), 'DEPOSIT') RETURNING id INTO eid;
            IF r.opening > 0 THEN
                INSERT INTO ledger_lines (amount, created_at, side, account_id, journal_entry_id)
                    VALUES (r.opening, now(), 'CREDIT', r.account_id, eid);
                INSERT INTO ledger_lines (amount, created_at, side, account_id, journal_entry_id)
                    VALUES (r.opening, now(), 'DEBIT', NULL, eid);
            ELSE
                INSERT INTO ledger_lines (amount, created_at, side, account_id, journal_entry_id)
                    VALUES (-r.opening, now(), 'DEBIT', r.account_id, eid);
                INSERT INTO ledger_lines (amount, created_at, side, account_id, journal_entry_id)
                    VALUES (-r.opening, now(), 'CREDIT', NULL, eid);
            END IF;
        END IF;
    END LOOP;
END;
$$;
