-- Spielt einen JSON-Export der App in eine leere Datenbank ein. Jeder Schlüssel unter "tables" ist
-- ein Tabellenname, jedes Feld ein Spaltenname; die Reihenfolge ist so gewählt, dass Fremdschlüssel passen.
-- Das Dokument muss vorher in der temporären Tabelle _export liegen, so wie check.sh es macht.
--
-- Nur für die Prüfung. Der Server selbst gleicht über sync/SyncService.kt ab, dort mit Konfliktregeln.

INSERT INTO space (id) VALUES ('00000000-0000-0000-0000-000000000001');

DO $$
DECLARE
    doc jsonb := (SELECT _export.doc FROM _export);
    t   text;
    columns text;
BEGIN
    IF doc ->> 'format' IS DISTINCT FROM 'hamstern-export' OR (doc ->> 'version')::int <> 1 THEN
        RAISE EXCEPTION 'Kein Hamstern-Export in Version 1';
    END IF;
    FOREACH t IN ARRAY ARRAY[
        'person', 'household', 'household_member', 'category', 'chain', 'chain_category', 'product', 'barcode',
        'store', 'store_zone', 'shopping_list', 'item', 'item_chain', 'item_requester',
        'walk', 'walk_event', 'store_layout', 'layout_zone', 'receipt', 'price',
        'shopping_trip', 'template', 'template_item', 'payment', 'meal', 'meal_item'
    ] LOOP
        SELECT string_agg(quote_ident(column_name), ', ') INTO columns FROM information_schema.columns
            WHERE table_schema = 'public' AND table_name = t AND column_name <> 'space_id';
        EXECUTE format('INSERT INTO %I (space_id, %s) SELECT $2, %s FROM jsonb_populate_recordset(NULL::%I, $1)', t, columns, columns, t)
            USING doc -> 'tables' -> t, '00000000-0000-0000-0000-000000000001'::uuid;
    END LOOP;
END $$;
