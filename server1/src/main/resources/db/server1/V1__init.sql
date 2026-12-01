CREATE TABLE leagues (
    id   INTEGER PRIMARY KEY,
    name TEXT NOT NULL
);

CREATE TABLE subscriptions (
    league_id       INTEGER NOT NULL REFERENCES leagues (id) ON DELETE CASCADE,
    football_league TEXT    NOT NULL,
    PRIMARY KEY (league_id, football_league)
);
