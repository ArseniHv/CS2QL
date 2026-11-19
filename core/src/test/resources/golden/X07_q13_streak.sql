-- X07_q13_streak
-- series
-- pov t = any
-- where streak(t) >= 3
-- measure winner = t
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
           s.winner_id AS winner
    FROM series s
    CROSS JOIN LATERAL (VALUES (s.team_a_id), (s.team_b_id)) AS pov(t)
    LEFT JOIN history h1 ON h1.series_id = s.id AND h1.team_id = pov.t
),
filtered AS (
    SELECT *
    FROM base
    WHERE streak_t >= $1
),
measured AS (
    SELECT *,
           winner = t AS measure
    FROM filtered
)
SELECT count(*) FILTER (WHERE measure) AS k,
       count(*) AS n,
       min(date) AS first_date,
       max(date) AS last_date
FROM measured;
-- params: $1 = 3 (INT)
