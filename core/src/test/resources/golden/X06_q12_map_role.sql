-- X06_q12_map_role
-- series bo3
-- pov t = map[2].winner
-- where score = 2-1
-- measure map[3].winner = t
WITH base AS (
    SELECT s.id AS series_id,
           s.played_on AS date,
           pov.t,
           greatest(s.maps_a, s.maps_b) AS score_won,
           least(s.maps_a, s.maps_b) AS score_lost,
           m3.winner_id AS map3_winner
    FROM series s
    JOIN maps m2 ON m2.series_id = s.id AND m2.number = 2 AND m2.played
    JOIN maps m3 ON m3.series_id = s.id AND m3.number = 3 AND m3.played
    CROSS JOIN LATERAL (VALUES (m2.winner_id)) AS pov(t)
    WHERE s.format = 'bo3'
),
filtered AS (
    SELECT *
    FROM base
    WHERE score_won = $1 AND score_lost = $2
),
measured AS (
    SELECT *,
           map3_winner = t AS measure
    FROM filtered
)
SELECT count(*) FILTER (WHERE measure) AS k,
       count(*) AS n,
       min(date) AS first_date,
       max(date) AS last_date
FROM measured;
-- params: $1 = 2 (INT), $2 = 1 (INT)
