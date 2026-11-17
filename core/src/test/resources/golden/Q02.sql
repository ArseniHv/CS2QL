-- Q02
-- series bo3
-- measure winner = map[1].winner
WITH base AS (
    SELECT s.id AS series_id,
           s.played_on AS date,
           s.winner_id AS winner,
           m1.winner_id AS map1_winner
    FROM series s
    JOIN maps m1 ON m1.series_id = s.id AND m1.number = 1 AND m1.played
    WHERE s.format = 'bo3'
),
measured AS (
    SELECT *,
           winner = map1_winner AS measure
    FROM base
)
SELECT count(*) FILTER (WHERE measure) AS k,
       count(*) AS n,
       min(date) AS first_date,
       max(date) AS last_date
FROM measured;
-- params: none
