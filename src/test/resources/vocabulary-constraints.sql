-- PostgreSQL integration checks, run after importing the supplied vocabulary catalog.
-- Every attempted mutation is rolled back by its inner exception block.
DO $$
DECLARE
    target_book vocabulary.ulid;
    other_unit vocabulary.ulid;
    target_unit vocabulary.ulid;
    existing_slug varchar(150);
BEGIN
    SELECT id INTO STRICT target_book FROM vocabulary.books ORDER BY id LIMIT 1;
    SELECT id,slug INTO STRICT target_unit,existing_slug FROM vocabulary.units WHERE book_id=target_book ORDER BY id LIMIT 1;
    SELECT id INTO STRICT other_unit FROM vocabulary.units WHERE book_id<>target_book ORDER BY id LIMIT 1;

    BEGIN
        INSERT INTO vocabulary.words(id,term,meaning_vi) VALUES('invalid-id','test','test');
        RAISE EXCEPTION 'FAIL: malformed ULID accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;

    BEGIN
        UPDATE vocabulary.units SET source_item_count=-1 WHERE id=target_unit;
        RAISE EXCEPTION 'FAIL: negative source count accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;

    BEGIN
        INSERT INTO vocabulary.units(id,book_id,slug,title,sort_order)
            VALUES('01ARZ3NDEKTSV4RRFFQ69G5FAV',target_book,existing_slug,'test',0);
        RAISE EXCEPTION 'FAIL: duplicate unit slug accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;

    BEGIN
        SET CONSTRAINTS ALL IMMEDIATE;
        UPDATE vocabulary.books SET free_unit_id=other_unit WHERE id=target_book;
        RAISE EXCEPTION 'FAIL: free unit from another book accepted';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;

    BEGIN
        INSERT INTO vocabulary.notebooks(id,title,visibility)
            VALUES('01ARZ3NDEKTSV4RRFFQ69G5FAV','test','PRIVATE');
        RAISE EXCEPTION 'FAIL: private notebook without owner accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
END $$;
SELECT 'PASS: ULID, nonnegative counts, scoped unit uniqueness, free-unit ownership, notebook ownership' AS result;
