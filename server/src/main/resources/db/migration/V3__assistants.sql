-- KI-Assistenten, die im Namen eines Kontos Artikel eintragen dürfen (OAuth 2.1).
-- Codes und Tokens werden nur als SHA-256-Hash gespeichert.

-- Ein Assistent, der sich selbst angemeldet hat (RFC 7591). Ein Eintrag allein erlaubt noch nichts.
CREATE TABLE oauth_client (
    id            UUID PRIMARY KEY,
    name          VARCHAR(80) NOT NULL,
    redirect_uris TEXT[]      NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Zustimmung eines Kontos. Wird sie gelöscht, sind auch alle Tokens weg.
CREATE TABLE oauth_grant (
    id           UUID PRIMARY KEY,
    user_id      UUID        NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    client_id    UUID        NOT NULL REFERENCES oauth_client (id) ON DELETE CASCADE,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_used_at TIMESTAMPTZ
);
CREATE INDEX oauth_grant_user_idx ON oauth_grant (user_id);

CREATE TABLE oauth_code (
    code_hash    VARCHAR(64) PRIMARY KEY,
    grant_id     UUID         NOT NULL REFERENCES oauth_grant (id) ON DELETE CASCADE,
    redirect_uri TEXT         NOT NULL,
    challenge    VARCHAR(128) NOT NULL,
    expires_at   TIMESTAMPTZ  NOT NULL,
    used_at      TIMESTAMPTZ
);

-- replaced_at: Refresh-Token, das schon gegen ein neues getauscht wurde.
CREATE TABLE oauth_token (
    token_hash  VARCHAR(64) PRIMARY KEY,
    grant_id    UUID        NOT NULL REFERENCES oauth_grant (id) ON DELETE CASCADE,
    kind        VARCHAR(10) NOT NULL CHECK (kind IN ('access', 'refresh')),
    expires_at  TIMESTAMPTZ NOT NULL,
    replaced_at TIMESTAMPTZ
);
CREATE INDEX oauth_token_grant_idx ON oauth_token (grant_id);
