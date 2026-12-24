-- Hamstern: Personen, Haushalte, Katalog, Listen, Läden, Laufwege, Kassenzettel und Preise.
--
-- Die Android-App führt dieselben Tabellen mit denselben Spalten lokal in SQLite, nur ohne space_id. Änderungen
-- immer auf beiden Seiten machen (android/app/src/main/kotlin/app/hamstern/data/Entities.kt) und in
-- sync/SyncTables.kt nachziehen. Hintergrund: docs/schema/README.md.
--
-- Regeln:
--   * space_id trennt die Daten verschiedener Gruppen. Startdaten haben auf jedem Gerät dieselben IDs, und jede
--     Gruppe darf sie für sich ändern. Deshalb gehört space_id zu jedem Schlüssel und jedem Verweis.
--   * IDs sind UUIDs und entstehen meist auf dem Gerät.
--   * updated_at ist der Zeitpunkt der letzten Änderung. Beim Abgleich gewinnt die jüngste.
--   * Gelöscht wird über deleted_at, damit andere Geräte die Löschung mitbekommen.
--   * Tabellen ohne updated_at gehören zu ihrer Elternzeile und werden mit ihr zusammen ersetzt.

-- Konten, die dieselben Daten sehen. revision zählt jede Änderung, daran erkennt die App, ob es Neues gibt.
CREATE TABLE space (
    id         UUID PRIMARY KEY,
    revision   BIGINT      NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Eine Person, für die eingekauft wird, auch Kinder oder Gäste ohne Konto. Welche Person zu welchem Konto gehört,
-- steht in space_member; user_id kommt aus der App und bleibt auf dem Server leer.
CREATE TABLE person (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    id         UUID NOT NULL,
    user_id    UUID,
    name       VARCHAR(80) NOT NULL,
    color      INTEGER     NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ,
    PRIMARY KEY (space_id, id)
);

CREATE TABLE household (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    id         UUID NOT NULL,
    name       VARCHAR(80) NOT NULL,
    created_by UUID,
    updated_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ,
    PRIMARY KEY (space_id, id),
    FOREIGN KEY (space_id, created_by) REFERENCES person (space_id, id)
);

CREATE TABLE household_member (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    household_id UUID        NOT NULL,
    person_id    UUID        NOT NULL,
    role         VARCHAR(10) NOT NULL CHECK (role IN ('admin', 'member')),
    joined_at    TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (space_id, household_id, person_id),
    FOREIGN KEY (space_id, household_id) REFERENCES household (space_id, id) ON DELETE CASCADE,
    FOREIGN KEY (space_id, person_id) REFERENCES person (space_id, id) ON DELETE CASCADE
);
CREATE INDEX household_member_person_idx ON household_member (space_id, person_id);

-- Kategorien in drei Ebenen: 1 grob, 2 mittel (Bereich im Laden), 3 fein.
CREATE TABLE category (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    id         UUID NOT NULL,
    parent_id  UUID,
    level      SMALLINT     NOT NULL CHECK (level BETWEEN 1 AND 3),
    name       VARCHAR(80)  NOT NULL,
    icon       VARCHAR(40)  NOT NULL,
    position   INTEGER      NOT NULL,
    updated_at TIMESTAMPTZ  NOT NULL,
    deleted_at TIMESTAMPTZ,
    PRIMARY KEY (space_id, id),
    CHECK ((level = 1) = (parent_id IS NULL)),
    FOREIGN KEY (space_id, parent_id) REFERENCES category (space_id, id)
);
CREATE INDEX category_parent_idx ON category (space_id, parent_id);

-- created_by leer = mitgelieferte Startkette. color ist ARGB als vorzeichenbehaftete 32-Bit-Zahl.
CREATE TABLE chain (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    id         UUID NOT NULL,
    name       VARCHAR(80) NOT NULL,
    color      INTEGER     NOT NULL,
    created_by UUID,
    updated_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ,
    PRIMARY KEY (space_id, id),
    FOREIGN KEY (space_id, created_by) REFERENCES person (space_id, id)
);

-- Sortimentsprofil: welche mittleren Kategorien eine Kette führt.
CREATE TABLE chain_category (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    chain_id    UUID NOT NULL,
    category_id UUID NOT NULL,
    PRIMARY KEY (space_id, chain_id, category_id),
    FOREIGN KEY (space_id, chain_id) REFERENCES chain (space_id, id) ON DELETE CASCADE,
    FOREIGN KEY (space_id, category_id) REFERENCES category (space_id, id)
);

-- Generische Produkte ("Papiertaschentücher"). icon leer = Icon der Kategorie.
CREATE TABLE product (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    id          UUID NOT NULL,
    name        VARCHAR(120) NOT NULL,
    category_id UUID,
    icon        VARCHAR(40),
    created_by  UUID,
    updated_at  TIMESTAMPTZ NOT NULL,
    deleted_at  TIMESTAMPTZ,
    PRIMARY KEY (space_id, id),
    FOREIGN KEY (space_id, category_id) REFERENCES category (space_id, id),
    FOREIGN KEY (space_id, created_by) REFERENCES person (space_id, id)
);
CREATE INDEX product_category_idx ON product (space_id, category_id);

-- Ein Produkt kann viele Barcodes haben (einen pro Marke), ein Barcode gehört zu genau einem Produkt.
-- EAN-13 oder EAN-8; zwölfstellige UPC-Codes mit führender Null.
CREATE TABLE barcode (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    ean        VARCHAR(13) NOT NULL CHECK (ean ~ '^([0-9]{8}|[0-9]{13})$'),
    product_id UUID        NOT NULL,
    added_by   UUID,
    updated_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ,
    PRIMARY KEY (space_id, ean),
    FOREIGN KEY (space_id, product_id) REFERENCES product (space_id, id),
    FOREIGN KEY (space_id, added_by) REFERENCES person (space_id, id)
);
CREATE INDEX barcode_product_idx ON barcode (space_id, product_id);

-- Filiale einer Kette.
CREATE TABLE store (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    id         UUID NOT NULL,
    chain_id   UUID         NOT NULL,
    name       VARCHAR(80)  NOT NULL,
    address    VARCHAR(200),
    created_by UUID,
    updated_at TIMESTAMPTZ  NOT NULL,
    deleted_at TIMESTAMPTZ,
    PRIMARY KEY (space_id, id),
    FOREIGN KEY (space_id, chain_id) REFERENCES chain (space_id, id),
    FOREIGN KEY (space_id, created_by) REFERENCES person (space_id, id)
);
CREATE INDEX store_chain_idx ON store (space_id, chain_id);

-- Bereich einer Filiale, aus einer Kategorie vorgeschlagen oder frei benannt.
CREATE TABLE store_zone (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    id          UUID NOT NULL,
    store_id    UUID        NOT NULL,
    name        VARCHAR(80) NOT NULL,
    category_id UUID,
    updated_at  TIMESTAMPTZ NOT NULL,
    deleted_at  TIMESTAMPTZ,
    PRIMARY KEY (space_id, id),
    FOREIGN KEY (space_id, store_id) REFERENCES store (space_id, id) ON DELETE CASCADE,
    FOREIGN KEY (space_id, category_id) REFERENCES category (space_id, id)
);
CREATE INDEX store_zone_store_idx ON store_zone (space_id, store_id);

-- is_inbox: der gemeinsame Topf für Artikel, die noch auf keine Liste verteilt sind. Einer pro Haushalt.
-- default_chain_id: neue Artikel dieser Liste werden gleich für diese Kette notiert.
CREATE TABLE shopping_list (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    id               UUID NOT NULL,
    name             VARCHAR(80) NOT NULL,
    owner_id         UUID,
    visibility       VARCHAR(10) NOT NULL CHECK (visibility IN ('household', 'private', 'invite')),
    is_inbox         BOOLEAN     NOT NULL DEFAULT FALSE,
    household_id     UUID,
    default_chain_id UUID,
    created_at       TIMESTAMPTZ NOT NULL,
    updated_at       TIMESTAMPTZ NOT NULL,
    deleted_at       TIMESTAMPTZ,
    PRIMARY KEY (space_id, id),
    CHECK (visibility = 'household' OR household_id IS NULL),
    FOREIGN KEY (space_id, owner_id) REFERENCES person (space_id, id),
    FOREIGN KEY (space_id, household_id) REFERENCES household (space_id, id),
    FOREIGN KEY (space_id, default_chain_id) REFERENCES chain (space_id, id)
);
CREATE INDEX shopping_list_household_idx ON shopping_list (space_id, household_id);

-- only_at_chain: nur bei den Ketten aus item_chain kaufen, nirgends sonst.
-- checked_store_id: Filiale, in der abgehakt wurde (Grundlage für spätere Preise).
-- checked_chain_id: Kette, bei der abgehakt wurde, auch ohne Filiale. Daraus folgt, was es wo gibt.
CREATE TABLE item (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    id               UUID NOT NULL,
    list_id          UUID         NOT NULL,
    product_id       UUID,
    name             VARCHAR(120) NOT NULL,
    quantity         NUMERIC(10, 3) CHECK (quantity > 0),
    unit             VARCHAR(20),
    category_id      UUID,
    note             VARCHAR(300),
    url              VARCHAR(2000), -- Link zu einem Online-Shop, nur http(s)
    only_at_chain    BOOLEAN      NOT NULL DEFAULT FALSE,
    added_by         UUID,
    checked          BOOLEAN      NOT NULL DEFAULT FALSE,
    checked_by       UUID,
    checked_at       TIMESTAMPTZ,
    checked_store_id UUID,
    checked_chain_id UUID,
    created_at       TIMESTAMPTZ  NOT NULL,
    updated_at       TIMESTAMPTZ  NOT NULL,
    deleted_at       TIMESTAMPTZ,
    PRIMARY KEY (space_id, id),
    CHECK (checked = (checked_at IS NOT NULL)),
    FOREIGN KEY (space_id, list_id) REFERENCES shopping_list (space_id, id) ON DELETE CASCADE,
    FOREIGN KEY (space_id, product_id) REFERENCES product (space_id, id),
    FOREIGN KEY (space_id, category_id) REFERENCES category (space_id, id),
    FOREIGN KEY (space_id, added_by) REFERENCES person (space_id, id),
    FOREIGN KEY (space_id, checked_by) REFERENCES person (space_id, id),
    FOREIGN KEY (space_id, checked_store_id) REFERENCES store (space_id, id),
    FOREIGN KEY (space_id, checked_chain_id) REFERENCES chain (space_id, id)
);
CREATE INDEX item_open_idx ON item (space_id, list_id) WHERE NOT checked AND deleted_at IS NULL;

CREATE TABLE item_chain (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    item_id  UUID NOT NULL,
    chain_id UUID NOT NULL,
    PRIMARY KEY (space_id, item_id, chain_id),
    FOREIGN KEY (space_id, item_id) REFERENCES item (space_id, id) ON DELETE CASCADE,
    FOREIGN KEY (space_id, chain_id) REFERENCES chain (space_id, id)
);

-- "Auf Wunsch von". share ist der Kostenanteil im Verhältnis zu den anderen; gleiche Werte = gleiche Teile.
CREATE TABLE item_requester (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    item_id   UUID          NOT NULL,
    person_id UUID          NOT NULL,
    share     NUMERIC(8, 4) NOT NULL DEFAULT 1 CHECK (share >= 0),
    PRIMARY KEY (space_id, item_id, person_id),
    FOREIGN KEY (space_id, item_id) REFERENCES item (space_id, id) ON DELETE CASCADE,
    FOREIGN KEY (space_id, person_id) REFERENCES person (space_id, id)
);

-- Eine Aufnahme des Laufwegs. ended_at leer = läuft gerade.
CREATE TABLE walk (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    id         UUID NOT NULL,
    store_id   UUID        NOT NULL,
    person_id  UUID,
    started_at TIMESTAMPTZ NOT NULL,
    ended_at   TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ,
    PRIMARY KEY (space_id, id),
    FOREIGN KEY (space_id, store_id) REFERENCES store (space_id, id) ON DELETE CASCADE,
    FOREIGN KEY (space_id, person_id) REFERENCES person (space_id, id)
);
CREATE INDEX walk_store_idx ON walk (space_id, store_id);

-- Bereich betreten (item_id leer) oder Artikel dort abgehakt. Aus diesen Rohdaten werden Reihenfolge
-- und Zuordnung Kategorie -> Bereich berechnet, deshalb gibt es dafür keine eigenen Tabellen.
CREATE TABLE walk_event (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    id          UUID NOT NULL,
    walk_id     UUID        NOT NULL,
    zone_id     UUID        NOT NULL,
    item_id     UUID,
    category_id UUID,
    at          TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (space_id, id),
    FOREIGN KEY (space_id, walk_id) REFERENCES walk (space_id, id) ON DELETE CASCADE,
    FOREIGN KEY (space_id, zone_id) REFERENCES store_zone (space_id, id) ON DELETE CASCADE,
    FOREIGN KEY (space_id, item_id) REFERENCES item (space_id, id),
    FOREIGN KEY (space_id, category_id) REFERENCES category (space_id, id)
);
CREATE INDEX walk_event_walk_idx ON walk_event (space_id, walk_id);

-- Eigene Anpassung eines Laufwegs. owner_id leer = gemeinsames Layout der Filiale.
CREATE TABLE store_layout (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    id                 UUID NOT NULL,
    store_id           UUID        NOT NULL,
    owner_id           UUID,
    based_on_layout_id UUID,
    updated_at         TIMESTAMPTZ NOT NULL,
    deleted_at         TIMESTAMPTZ,
    PRIMARY KEY (space_id, id),
    FOREIGN KEY (space_id, store_id) REFERENCES store (space_id, id) ON DELETE CASCADE,
    FOREIGN KEY (space_id, owner_id) REFERENCES person (space_id, id),
    FOREIGN KEY (space_id, based_on_layout_id) REFERENCES store_layout (space_id, id)
);
CREATE INDEX store_layout_store_idx ON store_layout (space_id, store_id);

CREATE TABLE layout_zone (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    layout_id   UUID    NOT NULL,
    zone_id     UUID    NOT NULL,
    position    INTEGER NOT NULL,
    hidden      BOOLEAN NOT NULL DEFAULT FALSE,
    is_stopover BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (space_id, layout_id, zone_id),
    FOREIGN KEY (space_id, layout_id) REFERENCES store_layout (space_id, id) ON DELETE CASCADE,
    FOREIGN KEY (space_id, zone_id) REFERENCES store_zone (space_id, id) ON DELETE CASCADE
);

-- Ein eingelesener Kassenzettel oder von Hand eingetragene Preise eines Einkaufs. Das Bild wird nicht aufbewahrt.
-- person_id hat bezahlt. other_cents ist der Teil der Summe ohne Produkt (Pfand, nicht Zugeordnetes), er zählt für alle.
CREATE TABLE receipt (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    id           UUID NOT NULL,
    person_id    UUID,
    chain_id     UUID,
    store_id     UUID,
    purchased_at TIMESTAMPTZ NOT NULL,
    total_cents  INTEGER,
    other_cents  INTEGER     NOT NULL DEFAULT 0,
    source       VARCHAR(10) NOT NULL CHECK (source IN ('pdf', 'photo', 'manual')),
    updated_at   TIMESTAMPTZ NOT NULL,
    deleted_at   TIMESTAMPTZ,
    PRIMARY KEY (space_id, id),
    FOREIGN KEY (space_id, person_id) REFERENCES person (space_id, id),
    FOREIGN KEY (space_id, chain_id) REFERENCES chain (space_id, id),
    FOREIGN KEY (space_id, store_id) REFERENCES store (space_id, id)
);

-- Was etwas zu einem Zeitpunkt gekostet hat, vom Kassenzettel (receipt_id) oder von Hand eingegeben.
-- Alle Zeilen einer Kette sind zusammen ihr Sortiment mit Preisverlauf.
-- amount_cents gilt für die ganze quantity, unit leer = Stück.
-- raw_text: So heißt das Produkt auf dem Kassenzettel dieser Kette. Daran wird es beim nächsten Mal erkannt.
CREATE TABLE price (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    id           UUID NOT NULL,
    chain_id     UUID,
    store_id     UUID,
    product_id   UUID,
    name         VARCHAR(120)   NOT NULL,
    item_id      UUID,
    receipt_id   UUID,
    raw_text     VARCHAR(120),
    amount_cents INTEGER        NOT NULL CHECK (amount_cents > 0),
    quantity     NUMERIC(10, 3) NOT NULL CHECK (quantity > 0),
    unit         VARCHAR(20),
    observed_at  TIMESTAMPTZ    NOT NULL,
    added_by     UUID,
    updated_at   TIMESTAMPTZ    NOT NULL,
    deleted_at   TIMESTAMPTZ,
    PRIMARY KEY (space_id, id),
    FOREIGN KEY (space_id, chain_id) REFERENCES chain (space_id, id),
    FOREIGN KEY (space_id, store_id) REFERENCES store (space_id, id),
    FOREIGN KEY (space_id, product_id) REFERENCES product (space_id, id),
    FOREIGN KEY (space_id, item_id) REFERENCES item (space_id, id),
    FOREIGN KEY (space_id, receipt_id) REFERENCES receipt (space_id, id) ON DELETE CASCADE,
    FOREIGN KEY (space_id, added_by) REFERENCES person (space_id, id)
);
CREATE INDEX price_chain_product_idx ON price (space_id, chain_id, product_id, observed_at DESC);

-- Ein Einkauf, damit andere sehen, wer gerade wo unterwegs ist. ended_at leer = läuft.
CREATE TABLE shopping_trip (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    id         UUID NOT NULL,
    person_id  UUID,
    chain_id   UUID,
    store_id   UUID,
    started_at TIMESTAMPTZ NOT NULL,
    ended_at   TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ,
    PRIMARY KEY (space_id, id),
    FOREIGN KEY (space_id, person_id) REFERENCES person (space_id, id),
    FOREIGN KEY (space_id, chain_id) REFERENCES chain (space_id, id),
    FOREIGN KEY (space_id, store_id) REFERENCES store (space_id, id)
);

-- Vorlage oder Rezept. Die Mengen in template_item gelten für servings Personen.
CREATE TABLE template (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    id         UUID NOT NULL,
    name       VARCHAR(80) NOT NULL,
    servings   INTEGER     NOT NULL CHECK (servings > 0),
    visibility VARCHAR(20) NOT NULL CHECK (visibility IN ('private', 'household')),
    created_by UUID,
    updated_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ,
    PRIMARY KEY (space_id, id),
    FOREIGN KEY (space_id, created_by) REFERENCES person (space_id, id)
);

CREATE TABLE template_item (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    template_id UUID         NOT NULL,
    position    INTEGER      NOT NULL,
    name        VARCHAR(120) NOT NULL,
    quantity    NUMERIC(10, 3),
    unit        VARCHAR(20),
    PRIMARY KEY (space_id, template_id, position),
    FOREIGN KEY (space_id, template_id) REFERENCES template (space_id, id) ON DELETE CASCADE
);

-- Beglichene Schulden. Wer wem etwas schuldet, wird aus receipt, price, item_requester.share und payment berechnet.
CREATE TABLE payment (
    space_id UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    id             UUID NOT NULL,
    from_person_id UUID        NOT NULL,
    to_person_id   UUID        NOT NULL,
    amount_cents   INTEGER     NOT NULL CHECK (amount_cents > 0),
    paid_at        TIMESTAMPTZ NOT NULL,
    updated_at     TIMESTAMPTZ NOT NULL,
    deleted_at     TIMESTAMPTZ,
    PRIMARY KEY (space_id, id),
    FOREIGN KEY (space_id, from_person_id) REFERENCES person (space_id, id),
    FOREIGN KEY (space_id, to_person_id) REFERENCES person (space_id, id)
);

-- Welches Konto zu welcher Gruppe gehört, und welche Person es dort ist (nach dem ersten Abgleich).
CREATE TABLE space_member (
    user_id   UUID PRIMARY KEY REFERENCES app_user (id) ON DELETE CASCADE,
    space_id  UUID NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    person_id UUID,
    FOREIGN KEY (space_id, person_id) REFERENCES person (space_id, id)
);
CREATE INDEX space_member_space_idx ON space_member (space_id);
