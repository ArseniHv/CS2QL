-- The web app's own state, kept apart from the dataset versions (schema cs2ql_app, Milestone 7).
-- A permalink is a query and the dataset version it ran on. The answer is recomputed from them, and the same
-- normalised query on the same version always gives the same answer (docs/decisions.md, "Permalinks").

CREATE TABLE permalinks (
    query_hash  text NOT NULL CHECK (query_hash ~ '^[0-9a-f]{64}$'),  -- SHA-256 of the canonical form
    dataset     text NOT NULL,                                        -- schema of the dataset version
    query_text  text NOT NULL,                                        -- as first written; same hash, same meaning
    created_at  timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (query_hash, dataset)
);
