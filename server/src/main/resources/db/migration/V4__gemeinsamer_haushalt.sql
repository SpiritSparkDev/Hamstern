-- Mehrere Konten in einem Haushalt: Einladungen und persönliche Listen, die nur das eigene Konto sieht.

-- owner_user_id: Konto, dem eine private Liste gehört. Bei visibility = household leer. Bewusst das Konto und nicht
-- owner_id (person): Welche Person man ist, behauptet das Gerät selbst.
-- shared_once: Stand schon einmal auf einer gemeinsamen Liste. Wird so etwas privat, müssen die anderen Geräte es löschen.
ALTER TABLE shopping_list
    ADD COLUMN owner_user_id UUID REFERENCES app_user (id) ON DELETE CASCADE,
    ADD COLUMN shared_once   BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE item ADD COLUMN shared_once BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE shopping_list SET shared_once = TRUE;
UPDATE item SET shared_once = TRUE;
CREATE INDEX shopping_list_owner_idx ON shopping_list (owner_user_id) WHERE owner_user_id IS NOT NULL;

-- Private Artikel verschwinden mit ihrem Konto wirklich. Preise und Laufwege, die auf sie zeigen, bleiben.
ALTER TABLE walk_event
    DROP CONSTRAINT walk_event_space_id_item_id_fkey,
    ADD FOREIGN KEY (space_id, item_id) REFERENCES item (space_id, id) ON DELETE SET NULL (item_id);
ALTER TABLE price
    DROP CONSTRAINT price_space_id_item_id_fkey,
    ADD FOREIGN KEY (space_id, item_id) REFERENCES item (space_id, id) ON DELETE SET NULL (item_id);

-- person_created: Der Server hat die Person angelegt, weil es noch keine App gab. Meldet sich eine, gilt deren Person.
ALTER TABLE space_member ADD COLUMN person_created BOOLEAN NOT NULL DEFAULT FALSE;

-- Einladung in einen Haushalt. Gilt einmal; gespeichert wird nur der SHA-256-Hash des Codes.
CREATE TABLE space_invite (
    code_hash  VARCHAR(64) PRIMARY KEY,
    space_id   UUID        NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    created_by UUID        NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX space_invite_space_idx ON space_invite (space_id);
