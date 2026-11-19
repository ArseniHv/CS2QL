-- Q04
-- series bo3
-- pov t = any
-- where maps(t) ~ "LWW"
-- measure count
WITH base AS (
    SELECT s.id AS series_id,
           s.played_on AS date,
           pov.t,
           CASE WHEN pov.t IN (s.team_a_id, s.team_b_id) THEN (SELECT string_agg(CASE WHEN x.winner_id = pov.t THEN 'W' ELSE 'L' END, '' ORDER BY x.number) FROM maps x WHERE x.series_id = s.id AND x.played) END AS maps_t
    FROM series s
    CROSS JOIN LATERAL (VALUES (s.team_a_id), (s.team_b_id)) AS pov(t)
    WHERE s.format = 'bo3'
),
filtered AS (
    SELECT *
    FROM base
    WHERE maps_t ~ $1
)
SELECT count(*) AS n,
       min(date) AS first_date,
       max(date) AS last_date
FROM filtered;
-- params: $1 = ^(LWW)$ (TEXT)
