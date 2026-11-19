-- Q15
-- series
-- pov t = any
-- where series(t, 5) ~ "L*W?L*"
-- measure winner = t
WITH history AS (
    SELECT ts.series_id,
           ts.team_id,
           string_agg(CASE WHEN ts.won THEN 'W' ELSE 'L' END, '') OVER last_5 AS last_5,
           count(*) OVER last_5 AS last_5_len
    FROM team_series ts
    WINDOW w AS (PARTITION BY ts.team_id ORDER BY ts.team_seq),
           last_5 AS (w ROWS BETWEEN 5 PRECEDING AND 1 PRECEDING)
),
base AS (
    SELECT s.id AS series_id,
           s.played_on AS date,
           pov.t,
           CASE WHEN h1.last_5_len = 5 THEN h1.last_5 END AS series_t_5,
           s.winner_id AS winner
    FROM series s
    CROSS JOIN LATERAL (VALUES (s.team_a_id), (s.team_b_id)) AS pov(t)
    LEFT JOIN history h1 ON h1.series_id = s.id AND h1.team_id = pov.t
),
filtered AS (
    SELECT *,
           series_t_5 ~ $1 AS kept
    FROM base
),
measured AS (
    SELECT *,
           winner = t AS measure,
           CASE WHEN kept IS NULL AND series_t_5 IS NULL THEN 'short history'
           END AS excluded
    FROM filtered
    WHERE kept IS NOT FALSE
)
SELECT count(*) FILTER (WHERE excluded IS NULL AND measure) AS k,
       count(*) FILTER (WHERE excluded IS NULL) AS n,
       count(*) FILTER (WHERE excluded = 'short history') AS excluded_short_history,
       min(date) FILTER (WHERE excluded IS NULL) AS first_date,
       max(date) FILTER (WHERE excluded IS NULL) AS last_date
FROM measured;
-- params: $1 = ^(L*W?L*)$ (TEXT)
