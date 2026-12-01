CREATE TABLE users (
    id            SERIAL PRIMARY KEY,
    username      TEXT NOT NULL,
    email         TEXT NOT NULL,
    password_hash TEXT NOT NULL
);
CREATE UNIQUE INDEX users_username_key ON users (LOWER(username));
CREATE UNIQUE INDEX users_email_key ON users (LOWER(email));

-- Only a hash of each session token is stored.
CREATE TABLE sessions (
    token_hash TEXT PRIMARY KEY,
    user_id    INTEGER     NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    expires_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE leagues (
    id               SERIAL PRIMARY KEY,
    name             TEXT    NOT NULL,
    admin_user_id    INTEGER NOT NULL REFERENCES users (id),
    join_code        TEXT    NOT NULL UNIQUE,
    football_leagues TEXT    NOT NULL,
    port             INTEGER NOT NULL UNIQUE,
    status           TEXT    NOT NULL CHECK (status IN ('CREATING', 'ACTIVE'))
);

CREATE TABLE league_members (
    league_id INTEGER     NOT NULL REFERENCES leagues (id) ON DELETE CASCADE,
    user_id   INTEGER     NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    joined_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (league_id, user_id)
);

CREATE TABLE join_requests (
    id         BIGSERIAL PRIMARY KEY,
    league_id  INTEGER     NOT NULL REFERENCES leagues (id) ON DELETE CASCADE,
    user_id    INTEGER     NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    status     TEXT        NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'ACCEPTED', 'DECLINED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX join_requests_one_pending ON join_requests (league_id, user_id) WHERE status = 'PENDING';

-- Packets waiting for a league server to acknowledge them.
CREATE TABLE delivery_queue (
    id         BIGSERIAL PRIMARY KEY,
    league_id  INTEGER     NOT NULL REFERENCES leagues (id) ON DELETE CASCADE,
    packet_id  TEXT        NOT NULL UNIQUE,
    type       TEXT        NOT NULL,
    payload    TEXT        NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
