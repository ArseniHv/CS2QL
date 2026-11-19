-- Q09
-- series bo3
-- pov t = map[1].picker
-- where map[1].winner != t
-- measure map[2].winner = t
WITH base AS (
    SELECT s.id AS series_id,
           s.played_on AS date,
           pov.t,
           m1.winner_id AS map1_winner,
           m2.winner_id AS map2_winner
    FROM series s
    JOIN maps m1 ON m1.series_id = s.id AND m1.number = 1 AND m1.played
    JOIN maps m2 ON m2.series_id = s.id AND m2.number = 2 AND m2.played
    CROSS JOIN LATERAL (VALUES (m1.picker_team_id)) AS pov(t)
    WHERE s.format = 'bo3'
),
filtered AS (
    SELECT *,
           map1_winner <> t AS kept
    FROM base
),
measured AS (
    SELECT *,
           map2_winner = t AS measure,
           CASE WHEN t IS NULL THEN 'no picker'
           END AS excluded
    FROM filtered
    WHERE kept IS NOT FALSE
)
SELECT count(*) FILTER (WHERE excluded IS NULL AND measure) AS k,
       count(*) FILTER (WHERE excluded IS NULL) AS n,
       count(*) FILTER (WHERE excluded = 'no picker') AS excluded_no_picker,
       min(date) FILTER (WHERE excluded IS NULL) AS first_date,
       max(date) FILTER (WHERE excluded IS NULL) AS last_date
FROM measured;
-- params: none
