-- Materialise team_series (Milestone 6, docs/verification.md). EXPLAIN ANALYZE on lp_9ca9818f5795 showed every
-- history query rebuilding the view: 128,902 correlated map_seq lookups plus a window sort, 0.8 to 1 s each time,
-- twice in Q14. A dataset version never changes after it's loaded, so the rows can be computed once.
--
-- The view keeps its definition under a new name; the loader refreshes the materialised view after inserting
-- (DatasetLoader). Versions loaded before this migration get their rows here, since the view already has data.

ALTER VIEW team_series RENAME TO team_series_live;

CREATE MATERIALIZED VIEW team_series AS
SELECT series_id, team_id, opponent_id, format, played_on, played_order, won, maps_for, maps_against, map_seq,
       team_seq
FROM team_series_live;

-- History windows partition by team and order by team_seq, and read the rows in this order with no sort. An index
-- on (series_id, team_id) was tried and dropped: no plan of the benchmark queries used it.
CREATE UNIQUE INDEX team_series_team_seq ON team_series (team_id, team_seq);
