#!/usr/bin/env bash
# Prüft Schema und Export gegen ein echtes PostgreSQL: legt eine Wegwerf-Datenbank an, spielt den
# Export der App ein und vergleicht jede Zeile mit dem Original.
#
#   docs/schema/check.sh android/app/build/hamstern-export.json      (Zugang über PGHOST, PGUSER, ...)
set -euo pipefail
export_file=$(realpath "$1")
cd "$(dirname "$0")"

db="hamstern_check_$$"
psql -q -d postgres -c "CREATE DATABASE $db"
trap 'psql -q -d postgres -c "DROP DATABASE $db"' EXIT

psql -q -v ON_ERROR_STOP=1 -d "$db" <<SQL
\i ../../server/src/main/resources/db/migration/V1__accounts.sql
\i ../../server/src/main/resources/db/migration/V2__listen_und_laeden.sql
\i ../../server/src/main/resources/db/migration/V5__icon_und_farbe.sql
\i ../../server/src/main/resources/db/migration/V6__gerichte_planer.sql
CREATE TEMP TABLE _raw (line_no serial, line text);
\copy _raw (line) FROM '$export_file' WITH (FORMAT csv, DELIMITER E'\x01', QUOTE E'\x02')
CREATE TEMP TABLE _export AS SELECT string_agg(line, E'\n' ORDER BY line_no)::jsonb AS doc FROM _raw;
\i import.sql

DO \$\$
DECLARE
    t text;
    original jsonb;
    stored int;
    different int;
    columns text;
BEGIN
    FOR t, original IN SELECT key, value FROM _export, jsonb_each(doc -> 'tables') LOOP
        EXECUTE format('SELECT count(*) FROM %I', t) INTO stored;
        -- space_id gibt es nur auf dem Server.
        SELECT string_agg(quote_ident(column_name), ', ') INTO columns FROM information_schema.columns
            WHERE table_schema = 'public' AND table_name = t AND column_name <> 'space_id';
        -- Jede Zeile des Exports, durch die Spaltentypen gelesen, muss genau so gespeichert sein.
        EXECUTE format('SELECT count(*) FROM (SELECT %s FROM jsonb_populate_recordset(NULL::%I, \$1) EXCEPT SELECT %s FROM %I) x', columns, t, columns, t)
            INTO different USING original;
        IF stored <> jsonb_array_length(original) OR different > 0 THEN
            RAISE EXCEPTION 'Tabelle %: % Zeilen exportiert, % gespeichert, % abweichend', t, jsonb_array_length(original), stored, different;
        END IF;
        -- Umgekehrt darf der Export keine Spalte enthalten, die es in PostgreSQL nicht gibt, und keine auslassen.
        IF EXISTS (
            (SELECT jsonb_object_keys(r) FROM jsonb_array_elements(original) r)
            EXCEPT (SELECT column_name::text FROM information_schema.columns WHERE table_schema = 'public' AND table_name = t)
        ) OR (stored > 0 AND EXISTS (
            (SELECT column_name::text FROM information_schema.columns WHERE table_schema = 'public' AND table_name = t AND column_name <> 'space_id')
            EXCEPT (SELECT jsonb_object_keys(r) FROM jsonb_array_elements(original) r)
        )) THEN
            RAISE EXCEPTION 'Tabelle %: Spalten im Export und in PostgreSQL unterscheiden sich', t;
        END IF;
        RAISE NOTICE '% ok (% Zeilen)', rpad(t, 17), stored;
    END LOOP;
END \$\$;
SQL
echo "Export passt vollständig in das PostgreSQL-Schema."
