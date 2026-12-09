-- Which scheduled jobs ran, so a restart neither repeats nor skips one.
CREATE TABLE job_log (
    job_date DATE NOT NULL,
    job_type TEXT NOT NULL CHECK (job_type IN ('MATCHES', 'RESULTS')),
    status   TEXT NOT NULL CHECK (status IN ('DONE', 'FAILED')),
    PRIMARY KEY (job_date, job_type)
);

CREATE TABLE match_days (
    id            TEXT PRIMARY KEY,
    day_date      DATE    NOT NULL,
    competitions  TEXT    NOT NULL,
    matches       TEXT    NOT NULL,
    results_sent  BOOLEAN NOT NULL DEFAULT FALSE
);

-- Packets waiting for Server 2 to acknowledge them.
CREATE TABLE outbox (
    id        BIGSERIAL PRIMARY KEY,
    packet_id TEXT NOT NULL UNIQUE,
    type      TEXT NOT NULL,
    payload   TEXT NOT NULL
);
