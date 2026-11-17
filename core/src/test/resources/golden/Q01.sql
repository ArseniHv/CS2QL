-- Q01
-- series bo3 where score = 2-1 and date >= 2025-03-01
-- measure winner = map[1].winner
WITH base AS (
    SELECT s.id AS series_id,
           s.played_on AS date,
           greatest(s.maps_a, s.maps_b) AS score_won,
           least(s.maps_a, s.maps_b) AS score_lost,
           s.winner_id AS winner,
           m1.winner_id AS map1_winner
    FROM series s
    JOIN maps m1 ON m1.series_id = s.id AND m1.number = 1 AND m1.played
    WHERE s.format = 'bo3'
),
filtered AS (
    SELECT *
    FROM base
    WHERE score_won = $1 AND score_lost = $2 AND date >= $3
),
measured AS (
    SELECT *,
           winner = map1_winner AS measure
    FROM filtered
)
SELECT count(*) FILTER (WHERE measure) AS k,
       count(*) AS n,
       min(date) AS first_date,
       max(date) AS last_date
FROM measured;
-- params: $1 = 2 (INT), $2 = 1 (INT), $3 = 2025-03-01 (DATE)
