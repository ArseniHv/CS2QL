-- Q07
-- maps bo3 where not decider
-- measure winner = picker
-- group by number
WITH base AS (
    SELECT m.series_id,
           s.played_on AS date,
           m.is_decider AS decider,
           m.winner_id AS winner,
           m.picker_team_id AS picker,
           m.number
    FROM maps m
    JOIN series s ON s.id = m.series_id
    WHERE m.played AND s.format = 'bo3'
),
filtered AS (
    SELECT *
    FROM base
    WHERE NOT decider
),
measured AS (
    SELECT *,
           winner = picker AS measure,
           CASE WHEN picker IS NULL THEN 'no picker'
           END AS excluded
    FROM filtered
)
SELECT number,
       count(*) FILTER (WHERE excluded IS NULL AND measure) AS k,
       count(*) FILTER (WHERE excluded IS NULL) AS n,
       count(*) FILTER (WHERE excluded = 'no picker') AS excluded_no_picker,
       min(date) FILTER (WHERE excluded IS NULL) AS first_date,
       max(date) FILTER (WHERE excluded IS NULL) AS last_date
FROM measured
GROUP BY number
ORDER BY number;
-- params: none
