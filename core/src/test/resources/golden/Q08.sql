-- Q08
-- series bo3
-- pov t = map[1].winner
-- measure winner = t
-- group by map[1].picker = t
WITH base AS (
    SELECT s.id AS series_id,
           s.played_on AS date,
           pov.t,
           s.winner_id AS winner,
           m1.picker_team_id AS map1_picker
    FROM series s
    JOIN maps m1 ON m1.series_id = s.id AND m1.number = 1 AND m1.played
    CROSS JOIN LATERAL (VALUES (m1.winner_id)) AS pov(t)
    WHERE s.format = 'bo3'
),
measured AS (
    SELECT *,
           winner = t AS measure,
           map1_picker = t AS key1
    FROM base
)
SELECT key1,
       count(*) FILTER (WHERE measure) AS k,
       count(*) AS n,
       min(date) AS first_date,
       max(date) AS last_date
FROM measured
GROUP BY key1
ORDER BY key1;
-- params: none
