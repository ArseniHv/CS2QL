-- Q11
-- series bo3
-- pov t = stronger
-- where score = 2-1
-- measure map[3].winner = t
-- group by map[1].winner = t
WITH base AS (
    SELECT s.id AS series_id,
           s.played_on AS date,
           pov.t,
           greatest(s.maps_a, s.maps_b) AS score_won,
           least(s.maps_a, s.maps_b) AS score_lost,
           m3.winner_id AS map3_winner,
           m1.winner_id AS map1_winner
    FROM series s
    JOIN maps m1 ON m1.series_id = s.id AND m1.number = 1 AND m1.played
    JOIN maps m3 ON m3.series_id = s.id AND m3.number = 3 AND m3.played
    LEFT JOIN team_strength ra ON ra.series_id = s.id AND ra.team_id = s.team_a_id
    LEFT JOIN team_strength rb ON rb.series_id = s.id AND rb.team_id = s.team_b_id
    CROSS JOIN LATERAL (VALUES (CASE WHEN ra.rating_before > rb.rating_before THEN s.team_a_id WHEN rb.rating_before > ra.rating_before THEN s.team_b_id END)) AS pov(t)
    WHERE s.format = 'bo3'
),
filtered AS (
    SELECT *,
           score_won = $1 AND score_lost = $2 AS kept
    FROM base
),
measured AS (
    SELECT *,
           map3_winner = t AS measure,
           map1_winner = t AS key1,
           CASE WHEN t IS NULL THEN 'no stronger team'
           END AS excluded
    FROM filtered
    WHERE kept IS NOT FALSE
)
SELECT key1,
       count(*) FILTER (WHERE excluded IS NULL AND measure) AS k,
       count(*) FILTER (WHERE excluded IS NULL) AS n,
       count(*) FILTER (WHERE excluded = 'no stronger team') AS excluded_no_stronger_team,
       min(date) FILTER (WHERE excluded IS NULL) AS first_date,
       max(date) FILTER (WHERE excluded IS NULL) AS last_date
FROM measured
GROUP BY key1
ORDER BY key1;
-- params: $1 = 2 (INT), $2 = 1 (INT)
