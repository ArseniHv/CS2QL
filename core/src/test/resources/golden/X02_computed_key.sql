-- X02_computed_key
-- series bo3 where score = 2-1 measure map[3].winner = winner group by map[1].winner = map[2].winner, lan
WITH base AS (
    SELECT s.id AS series_id,
           s.played_on AS date,
           greatest(s.maps_a, s.maps_b) AS score_won,
           least(s.maps_a, s.maps_b) AS score_lost,
           m3.winner_id AS map3_winner,
           s.winner_id AS winner,
           m1.winner_id AS map1_winner,
           m2.winner_id AS map2_winner,
           e.is_lan AS lan
    FROM series s
    JOIN maps m1 ON m1.series_id = s.id AND m1.number = 1 AND m1.played
    JOIN maps m2 ON m2.series_id = s.id AND m2.number = 2 AND m2.played
    JOIN maps m3 ON m3.series_id = s.id AND m3.number = 3 AND m3.played
    LEFT JOIN events e ON e.id = s.event_id
    WHERE s.format = 'bo3'
),
filtered AS (
    SELECT *
    FROM base
    WHERE score_won = $1 AND score_lost = $2
),
measured AS (
    SELECT *,
           map3_winner = winner AS measure,
           map1_winner = map2_winner AS key1
    FROM filtered
)
SELECT key1,
       lan,
       count(*) FILTER (WHERE measure) AS k,
       count(*) AS n,
       min(date) AS first_date,
       max(date) AS last_date
FROM measured
GROUP BY key1, lan
ORDER BY key1, lan;
-- params: $1 = 2 (INT), $2 = 1 (INT)
