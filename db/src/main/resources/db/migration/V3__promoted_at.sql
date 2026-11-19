-- Default dataset version (Milestone 7, the monthly refresh). A refresh loads a new version without making it the
-- default; `ingest promote <version>` sets promoted_at, and the version promoted most recently is the default for
-- new queries. Rolling back is promoting the old version again, so the history of promotions stays visible.
-- Permalinks name their own version and never read this.

ALTER TABLE dataset_versions ADD COLUMN promoted_at timestamptz;
