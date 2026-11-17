-- CS2QL schema, Flyway migration V1.
--
-- The db module applies it into one PostgreSQL schema per dataset version, so queries never need a version
-- filter. The hand-written SQL in docs/examples.md targets it, and research/m1/run_examples.py also applies it
-- directly. Never edit an applied migration: add V2, V3 and so on.

CREATE TABLE dataset_versions (
    id            text PRIMARY KEY,           -- e.g. 'prototype-2025-09'
    created_at    timestamptz NOT NULL,
    sources       jsonb NOT NULL,             -- name, version, licence, attribution
    capabilities  jsonb NOT NULL,             -- language capabilities this dataset supports, with coverage
    row_counts    jsonb NOT NULL,
    hash          text NOT NULL
);

CREATE TABLE teams (
    id    integer PRIMARY KEY,
    name  text NOT NULL UNIQUE
);

-- Lookups are case-insensitive: compare lower(alias).
CREATE TABLE team_aliases (
    team_id     integer NOT NULL REFERENCES teams,
    alias       text NOT NULL,
    valid_from  date,
    valid_to    date,
    PRIMARY KEY (team_id, alias)
);

CREATE TABLE events (
    id          integer PRIMARY KEY,
    name        text NOT NULL,
    tier        text,                         -- labels are dataset-defined, e.g. S/A/B/C (Liquipedia) or 1/2/3 (Kaggle)
    is_lan      boolean,
    start_date  date,
    end_date    date
);

CREATE TABLE series (
    id            integer PRIMARY KEY,
    event_id      integer REFERENCES events,
    format        text NOT NULL CHECK (format IN ('bo1', 'bo3', 'bo5')),
    played_on     date NOT NULL,
    played_order  integer NOT NULL UNIQUE,    -- global chronological order; breaks ties within a day
    team_a_id     integer NOT NULL REFERENCES teams,
    team_b_id     integer NOT NULL REFERENCES teams,
    maps_a        integer NOT NULL,
    maps_b        integer NOT NULL,
    winner_id     integer NOT NULL REFERENCES teams,
    source        text NOT NULL,
    CHECK (team_a_id <> team_b_id),
    CHECK (winner_id IN (team_a_id, team_b_id))
);

-- Played maps first, in play order. An unplayed map (such as the decider of a 2-0) follows them with played = false.
CREATE TABLE maps (
    series_id       integer NOT NULL REFERENCES series,
    number          integer NOT NULL,         -- 1-based play order
    map_name        text NOT NULL,
    played          boolean NOT NULL,
    picker_team_id  integer REFERENCES teams, -- null for the decider, or when picks are unknown
    is_decider      boolean NOT NULL,
    winner_id       integer REFERENCES teams, -- null when not played
    score_a         integer,                  -- rounds; null when not played or unknown
    score_b         integer,
    PRIMARY KEY (series_id, number)
);

CREATE TABLE veto_steps (
    series_id  integer NOT NULL REFERENCES series,
    step       integer NOT NULL,
    team_id    integer REFERENCES teams,      -- null for the decider
    action     text NOT NULL CHECK (action IN ('ban', 'pick', 'decider')),
    map_name   text NOT NULL,
    PRIMARY KEY (series_id, step)
);

-- Team rating before the series, from strictly earlier series only. The dataset manifest says what the rating is:
-- 'elo' (calibrated, so control strength works) or 'rank' (ordering only, so only stronger/weaker work).
CREATE TABLE team_strength (
    team_id        integer NOT NULL REFERENCES teams,
    series_id      integer NOT NULL REFERENCES series,
    rating_before  numeric NOT NULL,
    PRIMARY KEY (team_id, series_id)
);

-- One row per team per series. pov roles, maps(t) and the history functions all read this shape.
CREATE VIEW team_series AS
SELECT s.id AS series_id,
       x.team_id,
       x.opponent_id,
       s.format,
       s.played_on,
       s.played_order,
       s.winner_id = x.team_id AS won,
       x.maps_for,
       x.maps_against,
       (SELECT string_agg(CASE WHEN m.winner_id = x.team_id THEN 'W' ELSE 'L' END, '' ORDER BY m.number)
          FROM maps m
         WHERE m.series_id = s.id AND m.played) AS map_seq,
       row_number() OVER (PARTITION BY x.team_id ORDER BY s.played_order) AS team_seq
FROM series s
CROSS JOIN LATERAL (VALUES (s.team_a_id, s.team_b_id, s.maps_a, s.maps_b),
                           (s.team_b_id, s.team_a_id, s.maps_b, s.maps_a))
       AS x(team_id, opponent_id, maps_for, maps_against);
