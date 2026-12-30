-- Gerichte-Planer: Mahlzeiten je Tag mit ihren Zutaten. Gespeicherte Gerichte zum Wiederverwenden sind template und template_item.

CREATE TABLE meal (
    space_id   UUID        NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    id         UUID        NOT NULL,
    day        DATE        NOT NULL,
    -- 'breakfast', 'lunch', 'dinner', 'snack' oder leer. Ein Tag darf von jedem beliebig viele haben.
    slot       VARCHAR(20),
    name       VARCHAR(80) NOT NULL,
    servings   INTEGER     NOT NULL CHECK (servings > 0),
    created_by UUID,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ,
    PRIMARY KEY (space_id, id),
    FOREIGN KEY (space_id, created_by) REFERENCES person (space_id, id)
);

-- item_id: Artikel auf der Einkaufsliste, zu dem die Zutat gehört. Brauchen mehrere Mahlzeiten dasselbe, zeigen sie auf
-- denselben Artikel; daraus ergibt sich der Hinweis, wofür er gebraucht wird. Der Verweis steht hier und nicht am Artikel,
-- damit ältere Apps ihn beim Ändern des Artikels nicht löschen.
-- item_created: Der Artikel steht nur wegen des Planers auf der Liste und darf mit der letzten Mahlzeit verschwinden.
-- at_home: Ist schon da und muss nicht gekauft werden.
CREATE TABLE meal_item (
    space_id     UUID         NOT NULL REFERENCES space (id) ON DELETE CASCADE,
    meal_id      UUID         NOT NULL,
    position     INTEGER      NOT NULL,
    name         VARCHAR(120) NOT NULL,
    quantity     NUMERIC(10, 3),
    unit         VARCHAR(20),
    item_id      UUID,
    item_created BOOLEAN      NOT NULL,
    at_home      BOOLEAN      NOT NULL,
    PRIMARY KEY (space_id, meal_id, position),
    FOREIGN KEY (space_id, meal_id) REFERENCES meal (space_id, id) ON DELETE CASCADE,
    FOREIGN KEY (space_id, item_id) REFERENCES item (space_id, id) ON DELETE SET NULL (item_id)
);
CREATE INDEX meal_item_item_idx ON meal_item (space_id, item_id) WHERE item_id IS NOT NULL;
