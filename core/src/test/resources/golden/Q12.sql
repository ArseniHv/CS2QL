-- Q12
-- series bo3
-- pov t = map[2].winner
-- where score = 2-1
-- measure map[3].winner = t
-- control strength
WITH base AS (
    SELECT s.id AS series_id,
           s.played_on AS date,
           pov.t,
           greatest(s.maps_a, s.maps_b) AS score_won,
           least(s.maps_a, s.maps_b) AS score_lost,
           m3.winner_id AS map3_winner,
           ra.rating_before - rb.rating_before AS elo_gap
    FROM series s
    JOIN maps m2 ON m2.series_id = s.id AND m2.number = 2 AND m2.played
    JOIN maps m3 ON m3.series_id = s.id AND m3.number = 3 AND m3.played
    CROSS JOIN LATERAL (VALUES (m2.winner_id)) AS pov(t)
    LEFT JOIN team_strength ra ON ra.series_id = s.id AND ra.team_id = s.team_a_id
    LEFT JOIN team_strength rb ON rb.series_id = s.id AND rb.team_id = s.team_b_id
    WHERE s.format = 'bo3'
),
filtered AS (
    SELECT *
    FROM base
    WHERE score_won = $1 AND score_lost = $2
),
measured AS (
    SELECT *,
           map3_winner = t AS measure,
           CASE WHEN elo_gap IS NULL THEN 'no rating'
           END AS excluded
    FROM filtered
)
SELECT count(*) FILTER (WHERE excluded IS NULL AND measure) AS k,
       count(*) FILTER (WHERE excluded IS NULL) AS n,
       count(*) FILTER (WHERE excluded = 'no rating') AS excluded_no_rating,
       min(date) FILTER (WHERE excluded IS NULL) AS first_date,
       max(date) FILTER (WHERE excluded IS NULL) AS last_date
FROM measured;
-- params: $1 = 2 (INT), $2 = 1 (INT)
