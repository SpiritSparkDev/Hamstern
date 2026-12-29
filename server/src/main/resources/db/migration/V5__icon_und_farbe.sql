-- Icon und Farbe, die jemand für einen Artikel gewählt hat. Leer = wie die Kategorie. Am Produkt gemerkt fürs nächste Mal.
-- icon ist ein Tabler-Name, color die Nummer einer Farbe der Palette (0 = Grün, siehe LocalTints in der App).
ALTER TABLE product ADD COLUMN color INTEGER;
ALTER TABLE item
    ADD COLUMN icon  VARCHAR(40),
    ADD COLUMN color INTEGER;
