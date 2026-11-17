-- Q17
-- maps
-- measure overtime
-- group by name
WITH base AS (
    SELECT m.series_id,
           s.played_on AS date,
           m.score_a + m.score_b > 24 AS overtime,
           m.map_name AS name
    FROM maps m
    JOIN series s ON s.id = m.series_id
    WHERE m.played
),
measured AS (
    SELECT *,
           overtime AS measure,
           CASE WHEN overtime IS NULL THEN 'no rounds'
           END AS excluded
    FROM base
)
SELECT name,
       count(*) FILTER (WHERE excluded IS NULL AND measure) AS k,
       count(*) FILTER (WHERE excluded IS NULL) AS n,
       count(*) FILTER (WHERE excluded = 'no rounds') AS excluded_no_rounds,
       min(date) FILTER (WHERE excluded IS NULL) AS first_date,
       max(date) FILTER (WHERE excluded IS NULL) AS last_date
FROM measured
GROUP BY name
ORDER BY name;
-- params: none
