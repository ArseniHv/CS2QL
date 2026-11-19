-- Q05
-- series bo3
-- pov t = any
-- where prev(t).lost and days_since(prev(t)) <= 3
-- measure winner = t
-- control strength
WITH history AS (
    SELECT ts.series_id,
           ts.team_id,
           lag(ts.played_on) OVER w AS prev_played_on,
           lag(ts.won) OVER w AS prev_won
    FROM team_series ts
    WINDOW w AS (PARTITION BY ts.team_id ORDER BY ts.team_seq)
),
base AS (
    SELECT s.id AS series_id,
           s.played_on AS date,
           pov.t,
           NOT h1.prev_won AS prev_t_lost,
           s.played_on - h1.prev_played_on AS days_since_prev_t,
           s.winner_id AS winner,
           ra.rating_before - rb.rating_before AS elo_gap
    FROM series s
    CROSS JOIN LATERAL (VALUES (s.team_a_id), (s.team_b_id)) AS pov(t)
    LEFT JOIN team_strength ra ON ra.series_id = s.id AND ra.team_id = s.team_a_id
    LEFT JOIN team_strength rb ON rb.series_id = s.id AND rb.team_id = s.team_b_id
    LEFT JOIN history h1 ON h1.series_id = s.id AND h1.team_id = pov.t
    WHERE s.format = 'bo3'
),
filtered AS (
    SELECT *,
           prev_t_lost AND days_since_prev_t <= $1 AS kept
    FROM base
),
measured AS (
    SELECT *,
           winner = t AS measure,
           CASE WHEN kept IS NULL AND prev_t_lost IS NULL THEN 'no previous series'
                WHEN kept IS NULL AND days_since_prev_t IS NULL THEN 'no previous series'
                WHEN elo_gap IS NULL THEN 'no rating'
           END AS excluded
    FROM filtered
    WHERE kept IS NOT FALSE
)
SELECT count(*) FILTER (WHERE excluded IS NULL AND measure) AS k,
       count(*) FILTER (WHERE excluded IS NULL) AS n,
       count(*) FILTER (WHERE excluded = 'no previous series') AS excluded_no_previous_series,
       count(*) FILTER (WHERE excluded = 'no rating') AS excluded_no_rating,
       min(date) FILTER (WHERE excluded IS NULL) AS first_date,
       max(date) FILTER (WHERE excluded IS NULL) AS last_date
FROM measured;
-- params: $1 = 3 (INT)
