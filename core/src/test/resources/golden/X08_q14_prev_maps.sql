-- X08_q14_prev_maps
-- series
-- pov t = any
-- where prev(t).maps ~ "LWW"
-- measure winner = t
WITH history AS (
    SELECT ts.series_id,
           ts.team_id,
           lag(ts.map_seq) OVER w AS prev_map_seq
    FROM team_series ts
    WINDOW w AS (PARTITION BY ts.team_id ORDER BY ts.team_seq)
),
base AS (
    SELECT s.id AS series_id,
           s.played_on AS date,
           pov.t,
           h1.prev_map_seq AS prev_t_maps,
           s.winner_id AS winner
    FROM series s
    CROSS JOIN LATERAL (VALUES (s.team_a_id), (s.team_b_id)) AS pov(t)
    LEFT JOIN history h1 ON h1.series_id = s.id AND h1.team_id = pov.t
),
filtered AS (
    SELECT *,
           prev_t_maps ~ $1 AS kept
    FROM base
),
measured AS (
    SELECT *,
           winner = t AS measure,
           CASE WHEN kept IS NULL AND prev_t_maps IS NULL THEN 'no previous series'
           END AS excluded
    FROM filtered
    WHERE kept IS NOT FALSE
)
SELECT count(*) FILTER (WHERE excluded IS NULL AND measure) AS k,
       count(*) FILTER (WHERE excluded IS NULL) AS n,
       count(*) FILTER (WHERE excluded = 'no previous series') AS excluded_no_previous_series,
       min(date) FILTER (WHERE excluded IS NULL) AS first_date,
       max(date) FILTER (WHERE excluded IS NULL) AS last_date
FROM measured;
-- params: $1 = ^(LWW)$ (TEXT)
