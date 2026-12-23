-- Hamstern: Personen, Haushalte, Katalog, Listen, Läden, Laufwege, Kassenzettel und Preise.
--
-- Diese Datei ist als Flyway-Migration V2 für den Server gedacht (V1 legt app_user und refresh_token an).
-- Die Android-App führt dieselben Tabellen mit denselben Spalten lokal in SQLite; ihr JSON-Export
-- lässt sich unverändert einspielen, siehe import.sql. Änderungen immer auf beiden Seiten machen
-- (android/app/src/main/kotlin/app/hamstern/data/Entities.kt).
--
-- Regeln:
--   * IDs sind UUIDs und entstehen auf dem Gerät. Startdaten haben auf allen Geräten dieselben IDs.
--   * updated_at ist der Zeitpunkt der letzten Änderung auf dem Gerät. Beim Abgleich gewinnt die jüngste.
--   * Gelöscht wird über deleted_at, damit andere Geräte die Löschung mitbekommen.
--   * Tabellen ohne updated_at gehören zu ihrer Elternzeile und werden mit ihr zusammen ersetzt.

-- Eine Person, für die eingekauft wird. user_id verknüpft sie mit einem Serverkonto;
-- Kinder oder Gäste ohne Konto haben keins.
CREATE TABLE person (
    id         UUID PRIMARY KEY,
    user_id    UUID UNIQUE REFERENCES app_user (id) ON DELETE SET NULL,
    name       VARCHAR(80) NOT NULL,
    color      INTEGER     NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ
);

CREATE TABLE household (
    id         UUID PRIMARY KEY,
    name       VARCHAR(80) NOT NULL,
    created_by UUID REFERENCES person (id),
    updated_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ
);

CREATE TABLE household_member (
    household_id UUID        NOT NULL REFERENCES household (id) ON DELETE CASCADE,
    person_id    UUID        NOT NULL REFERENCES person (id) ON DELETE CASCADE,
    role         VARCHAR(10) NOT NULL CHECK (role IN ('admin', 'member')),
    joined_at    TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (household_id, person_id)
);
CREATE INDEX household_member_person_idx ON household_member (person_id);

-- Kategorien in drei Ebenen: 1 grob, 2 mittel (Bereich im Laden), 3 fein.
CREATE TABLE category (
    id         UUID PRIMARY KEY,
    parent_id  UUID REFERENCES category (id),
    level      SMALLINT     NOT NULL CHECK (level BETWEEN 1 AND 3),
    name       VARCHAR(80)  NOT NULL,
    icon       VARCHAR(40)  NOT NULL,
    position   INTEGER      NOT NULL,
    updated_at TIMESTAMPTZ  NOT NULL,
    deleted_at TIMESTAMPTZ,
    CHECK ((level = 1) = (parent_id IS NULL))
);
CREATE INDEX category_parent_idx ON category (parent_id);

-- created_by leer = mitgelieferte Startkette. color ist ARGB als vorzeichenbehaftete 32-Bit-Zahl.
CREATE TABLE chain (
    id         UUID PRIMARY KEY,
    name       VARCHAR(80) NOT NULL,
    color      INTEGER     NOT NULL,
    created_by UUID REFERENCES person (id),
    updated_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ
);

-- Sortimentsprofil: welche mittleren Kategorien eine Kette führt.
CREATE TABLE chain_category (
    chain_id    UUID NOT NULL REFERENCES chain (id) ON DELETE CASCADE,
    category_id UUID NOT NULL REFERENCES category (id),
    PRIMARY KEY (chain_id, category_id)
);

-- Generische Produkte ("Papiertaschentücher"). icon leer = Icon der Kategorie.
CREATE TABLE product (
    id          UUID PRIMARY KEY,
    name        VARCHAR(120) NOT NULL,
    category_id UUID REFERENCES category (id),
    icon        VARCHAR(40),
    created_by  UUID REFERENCES person (id),
    updated_at  TIMESTAMPTZ NOT NULL,
    deleted_at  TIMESTAMPTZ
);
CREATE INDEX product_category_idx ON product (category_id);

-- Ein Produkt kann viele Barcodes haben (einen pro Marke), ein Barcode gehört zu genau einem Produkt.
-- EAN-13 oder EAN-8; zwölfstellige UPC-Codes mit führender Null.
CREATE TABLE barcode (
    ean        VARCHAR(13) PRIMARY KEY CHECK (ean ~ '^([0-9]{8}|[0-9]{13})$'),
    product_id UUID        NOT NULL REFERENCES product (id),
    added_by   UUID REFERENCES person (id),
    updated_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ
);
CREATE INDEX barcode_product_idx ON barcode (product_id);

-- Filiale einer Kette.
CREATE TABLE store (
    id         UUID PRIMARY KEY,
    chain_id   UUID         NOT NULL REFERENCES chain (id),
    name       VARCHAR(80)  NOT NULL,
    address    VARCHAR(200),
    created_by UUID REFERENCES person (id),
    updated_at TIMESTAMPTZ  NOT NULL,
    deleted_at TIMESTAMPTZ
);
CREATE INDEX store_chain_idx ON store (chain_id);

-- Bereich einer Filiale, aus einer Kategorie vorgeschlagen oder frei benannt.
CREATE TABLE store_zone (
    id          UUID PRIMARY KEY,
    store_id    UUID        NOT NULL REFERENCES store (id) ON DELETE CASCADE,
    name        VARCHAR(80) NOT NULL,
    category_id UUID REFERENCES category (id),
    updated_at  TIMESTAMPTZ NOT NULL,
    deleted_at  TIMESTAMPTZ
);
CREATE INDEX store_zone_store_idx ON store_zone (store_id);

-- is_inbox: der gemeinsame Topf für Artikel, die noch auf keine Liste verteilt sind. Einer pro Haushalt.
-- default_chain_id: neue Artikel dieser Liste werden gleich für diese Kette notiert.
CREATE TABLE shopping_list (
    id               UUID PRIMARY KEY,
    name             VARCHAR(80) NOT NULL,
    owner_id         UUID REFERENCES person (id),
    visibility       VARCHAR(10) NOT NULL CHECK (visibility IN ('household', 'private', 'invite')),
    is_inbox         BOOLEAN     NOT NULL DEFAULT FALSE,
    household_id     UUID REFERENCES household (id),
    default_chain_id UUID REFERENCES chain (id),
    created_at       TIMESTAMPTZ NOT NULL,
    updated_at       TIMESTAMPTZ NOT NULL,
    deleted_at       TIMESTAMPTZ,
    CHECK (visibility = 'household' OR household_id IS NULL)
);
CREATE INDEX shopping_list_household_idx ON shopping_list (household_id);

-- only_at_chain: nur bei den Ketten aus item_chain kaufen, nirgends sonst.
-- checked_store_id: Filiale, in der abgehakt wurde (Grundlage für spätere Preise).
-- checked_chain_id: Kette, bei der abgehakt wurde, auch ohne Filiale. Daraus folgt, was es wo gibt.
CREATE TABLE item (
    id               UUID PRIMARY KEY,
    list_id          UUID         NOT NULL REFERENCES shopping_list (id) ON DELETE CASCADE,
    product_id       UUID REFERENCES product (id),
    name             VARCHAR(120) NOT NULL,
    quantity         NUMERIC(10, 3) CHECK (quantity > 0),
    unit             VARCHAR(20),
    category_id      UUID REFERENCES category (id),
    note             VARCHAR(300),
    url              VARCHAR(2000), -- Link zu einem Online-Shop, nur http(s)
    only_at_chain    BOOLEAN      NOT NULL DEFAULT FALSE,
    added_by         UUID REFERENCES person (id),
    checked          BOOLEAN      NOT NULL DEFAULT FALSE,
    checked_by       UUID REFERENCES person (id),
    checked_at       TIMESTAMPTZ,
    checked_store_id UUID REFERENCES store (id),
    checked_chain_id UUID REFERENCES chain (id),
    created_at       TIMESTAMPTZ  NOT NULL,
    updated_at       TIMESTAMPTZ  NOT NULL,
    deleted_at       TIMESTAMPTZ,
    CHECK (checked = (checked_at IS NOT NULL))
);
CREATE INDEX item_open_idx ON item (list_id) WHERE NOT checked AND deleted_at IS NULL;

CREATE TABLE item_chain (
    item_id  UUID NOT NULL REFERENCES item (id) ON DELETE CASCADE,
    chain_id UUID NOT NULL REFERENCES chain (id),
    PRIMARY KEY (item_id, chain_id)
);

-- "Auf Wunsch von". share ist der Kostenanteil im Verhältnis zu den anderen; gleiche Werte = gleiche Teile.
CREATE TABLE item_requester (
    item_id   UUID          NOT NULL REFERENCES item (id) ON DELETE CASCADE,
    person_id UUID          NOT NULL REFERENCES person (id),
    share     NUMERIC(8, 4) NOT NULL DEFAULT 1 CHECK (share >= 0),
    PRIMARY KEY (item_id, person_id)
);

-- Eine Aufnahme des Laufwegs. ended_at leer = läuft gerade.
CREATE TABLE walk (
    id         UUID PRIMARY KEY,
    store_id   UUID        NOT NULL REFERENCES store (id) ON DELETE CASCADE,
    person_id  UUID REFERENCES person (id),
    started_at TIMESTAMPTZ NOT NULL,
    ended_at   TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ
);
CREATE INDEX walk_store_idx ON walk (store_id);

-- Bereich betreten (item_id leer) oder Artikel dort abgehakt. Aus diesen Rohdaten werden Reihenfolge
-- und Zuordnung Kategorie -> Bereich berechnet, deshalb gibt es dafür keine eigenen Tabellen.
CREATE TABLE walk_event (
    id          UUID PRIMARY KEY,
    walk_id     UUID        NOT NULL REFERENCES walk (id) ON DELETE CASCADE,
    zone_id     UUID        NOT NULL REFERENCES store_zone (id) ON DELETE CASCADE,
    item_id     UUID REFERENCES item (id) ON DELETE SET NULL,
    category_id UUID REFERENCES category (id),
    at          TIMESTAMPTZ NOT NULL
);
CREATE INDEX walk_event_walk_idx ON walk_event (walk_id);

-- Eigene Anpassung eines Laufwegs. owner_id leer = gemeinsames Layout der Filiale.
CREATE TABLE store_layout (
    id                 UUID PRIMARY KEY,
    store_id           UUID        NOT NULL REFERENCES store (id) ON DELETE CASCADE,
    owner_id           UUID REFERENCES person (id),
    based_on_layout_id UUID REFERENCES store_layout (id) ON DELETE SET NULL,
    updated_at         TIMESTAMPTZ NOT NULL,
    deleted_at         TIMESTAMPTZ
);
CREATE INDEX store_layout_store_idx ON store_layout (store_id);

CREATE TABLE layout_zone (
    layout_id   UUID    NOT NULL REFERENCES store_layout (id) ON DELETE CASCADE,
    zone_id     UUID    NOT NULL REFERENCES store_zone (id) ON DELETE CASCADE,
    position    INTEGER NOT NULL,
    hidden      BOOLEAN NOT NULL DEFAULT FALSE,
    is_stopover BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (layout_id, zone_id)
);

-- Nur auf dem Server, die App kennt diese beiden Tabellen noch nicht -----------------------------

-- Mitglieder von Einladungslisten (visibility = 'invite').
CREATE TABLE list_member (
    list_id   UUID        NOT NULL REFERENCES shopping_list (id) ON DELETE CASCADE,
    person_id UUID        NOT NULL REFERENCES person (id) ON DELETE CASCADE,
    role      VARCHAR(10) NOT NULL CHECK (role IN ('admin', 'member')),
    joined_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (list_id, person_id)
);

-- Einladung per QR-Code oder Link, zu einem Haushalt oder zu einer Liste. Vom Token wird nur der Hash gespeichert.
CREATE TABLE invite (
    id           UUID PRIMARY KEY,
    token_hash   VARCHAR(64) NOT NULL UNIQUE,
    household_id UUID REFERENCES household (id) ON DELETE CASCADE,
    list_id      UUID REFERENCES shopping_list (id) ON DELETE CASCADE,
    created_by   UUID        NOT NULL REFERENCES person (id) ON DELETE CASCADE,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at   TIMESTAMPTZ NOT NULL,
    max_uses     INTEGER CHECK (max_uses > 0),
    uses         INTEGER     NOT NULL DEFAULT 0,
    revoked_at   TIMESTAMPTZ,
    CHECK ((household_id IS NULL) <> (list_id IS NULL))
);

-- Ein eingelesener Kassenzettel oder von Hand eingetragene Preise eines Einkaufs. Das Bild wird nicht aufbewahrt.
-- person_id hat bezahlt. other_cents ist der Teil der Summe ohne Produkt (Pfand, nicht Zugeordnetes), er zählt für alle.
CREATE TABLE receipt (
    id           UUID PRIMARY KEY,
    person_id    UUID REFERENCES person (id),
    chain_id     UUID REFERENCES chain (id),
    store_id     UUID REFERENCES store (id),
    purchased_at TIMESTAMPTZ NOT NULL,
    total_cents  INTEGER,
    other_cents  INTEGER     NOT NULL DEFAULT 0,
    source       VARCHAR(10) NOT NULL CHECK (source IN ('pdf', 'photo', 'manual')),
    updated_at   TIMESTAMPTZ NOT NULL,
    deleted_at   TIMESTAMPTZ
);

-- Was etwas zu einem Zeitpunkt gekostet hat, vom Kassenzettel (receipt_id) oder von Hand eingegeben.
-- Alle Zeilen einer Kette sind zusammen ihr Sortiment mit Preisverlauf.
-- amount_cents gilt für die ganze quantity, unit leer = Stück.
-- raw_text: So heißt das Produkt auf dem Kassenzettel dieser Kette. Daran wird es beim nächsten Mal erkannt.
CREATE TABLE price (
    id           UUID PRIMARY KEY,
    chain_id     UUID REFERENCES chain (id),
    store_id     UUID REFERENCES store (id),
    product_id   UUID REFERENCES product (id),
    name         VARCHAR(120)   NOT NULL,
    item_id      UUID REFERENCES item (id) ON DELETE SET NULL,
    receipt_id   UUID REFERENCES receipt (id) ON DELETE CASCADE,
    raw_text     VARCHAR(120),
    amount_cents INTEGER        NOT NULL CHECK (amount_cents > 0),
    quantity     NUMERIC(10, 3) NOT NULL CHECK (quantity > 0),
    unit         VARCHAR(20),
    observed_at  TIMESTAMPTZ    NOT NULL,
    added_by     UUID REFERENCES person (id),
    updated_at   TIMESTAMPTZ    NOT NULL,
    deleted_at   TIMESTAMPTZ
);
CREATE INDEX price_chain_product_idx ON price (chain_id, product_id, observed_at DESC);

-- Ein Einkauf, damit andere sehen, wer gerade wo unterwegs ist. ended_at leer = läuft.
CREATE TABLE shopping_trip (
    id         UUID PRIMARY KEY,
    person_id  UUID REFERENCES person (id),
    chain_id   UUID REFERENCES chain (id),
    store_id   UUID REFERENCES store (id),
    started_at TIMESTAMPTZ NOT NULL,
    ended_at   TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ
);

-- Vorlage oder Rezept. Die Mengen in template_item gelten für servings Personen.
CREATE TABLE template (
    id         UUID PRIMARY KEY,
    name       VARCHAR(80) NOT NULL,
    servings   INTEGER     NOT NULL CHECK (servings > 0),
    visibility VARCHAR(20) NOT NULL CHECK (visibility IN ('private', 'household')),
    created_by UUID REFERENCES person (id),
    updated_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ
);

CREATE TABLE template_item (
    template_id UUID         NOT NULL REFERENCES template (id) ON DELETE CASCADE,
    position    INTEGER      NOT NULL,
    name        VARCHAR(120) NOT NULL,
    quantity    NUMERIC(10, 3),
    unit        VARCHAR(20),
    PRIMARY KEY (template_id, position)
);

-- Beglichene Schulden. Wer wem etwas schuldet, wird aus receipt, price, item_requester.share und payment berechnet.
CREATE TABLE payment (
    id             UUID PRIMARY KEY,
    from_person_id UUID        NOT NULL REFERENCES person (id),
    to_person_id   UUID        NOT NULL REFERENCES person (id),
    amount_cents   INTEGER     NOT NULL CHECK (amount_cents > 0),
    paid_at        TIMESTAMPTZ NOT NULL,
    updated_at     TIMESTAMPTZ NOT NULL,
    deleted_at     TIMESTAMPTZ
);
