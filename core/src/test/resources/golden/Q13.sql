-- Q13
-- series
-- pov t = any
-- where streak(t) >= 3
-- measure winner = t
-- control strength
WITH runs AS (
    SELECT ts.*,
           ts.team_seq - row_number() OVER (PARTITION BY ts.team_id, ts.won ORDER BY ts.team_seq) AS run_id
    FROM team_series ts
),
streaks AS (
    SELECT r.*,
           CASE WHEN r.won THEN 1 ELSE -1 END
             * row_number() OVER (PARTITION BY r.team_id, r.won, r.run_id ORDER BY r.team_seq) AS streak_after
    FROM runs r
),
history AS (
    SELECT ts.series_id,
           ts.team_id,
           coalesce(lag(ts.streak_after) OVER w, 0) AS streak
    FROM streaks ts
    WINDOW w AS (PARTITION BY ts.team_id ORDER BY ts.team_seq)
),
base AS (
    SELECT s.id AS series_id,
           s.played_on AS date,
           pov.t,
           h1.streak AS streak_t,
           s.winner_id AS winner,
           ra.rating_before - rb.rating_before AS elo_gap
    FROM series s
    CROSS JOIN LATERAL (VALUES (s.team_a_id), (s.team_b_id)) AS pov(t)
    LEFT JOIN team_strength ra ON ra.series_id = s.id AND ra.team_id = s.team_a_id
    LEFT JOIN team_strength rb ON rb.series_id = s.id AND rb.team_id = s.team_b_id
    LEFT JOIN history h1 ON h1.series_id = s.id AND h1.team_id = pov.t
),
filtered AS (
    SELECT *
    FROM base
    WHERE streak_t >= $1
),
measured AS (
    SELECT *,
           winner = t AS measure,
           CASE WHEN elo_gap IS NULL THEN 'no rating'
           END AS excluded
    FROM filtered
)
SELECT count(*) FILTER (WHERE excluded IS NULL AND measure) AS k,
       count(*) FILTER (WHERE excluded IS NULL) AS n,
       count(*) FILTER (WHERE excluded = 'no rating') AS excluded_no_rating,
       min(date) FILTER (WHERE excluded IS NULL) AS first_date,
       max(date) FILTER (WHERE excluded IS NULL) AS last_date
FROM measured;
-- params: $1 = 3 (INT)
