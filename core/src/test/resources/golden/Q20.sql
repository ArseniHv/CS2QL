-- Q20
-- series
-- measure avg maps_played
-- group by format
WITH base AS (
    SELECT s.id AS series_id,
           s.played_on AS date,
           s.maps_a + s.maps_b AS maps_played,
           s.format
    FROM series s
),
measured AS (
    SELECT *,
           maps_played AS measure
    FROM base
)
SELECT format,
       count(*) AS n,
       avg(measure) AS mean,
       min(date) AS first_date,
       max(date) AS last_date
FROM measured
GROUP BY format
ORDER BY format;
-- params: none
