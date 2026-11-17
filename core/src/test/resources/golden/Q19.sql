-- Q19
-- series bo3
-- measure maps_played = 3
-- group by decider_map
WITH base AS (
    SELECT s.id AS series_id,
           s.played_on AS date,
           s.maps_a + s.maps_b AS maps_played,
           (SELECT d.map_name FROM maps d WHERE d.series_id = s.id AND d.is_decider) AS decider_map
    FROM series s
    WHERE s.format = 'bo3'
),
measured AS (
    SELECT *,
           maps_played = $1 AS measure
    FROM base
)
SELECT decider_map,
       count(*) FILTER (WHERE measure) AS k,
       count(*) AS n,
       min(date) AS first_date,
       max(date) AS last_date
FROM measured
GROUP BY decider_map
ORDER BY decider_map;
-- params: $1 = 3 (INT)
