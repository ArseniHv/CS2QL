-- X04_score_set
-- series bo5 where score in {3-1, 3-2} and not Vitality in teams measure map[4].loser = loser
WITH base AS (
    SELECT s.id AS series_id,
           s.played_on AS date,
           greatest(s.maps_a, s.maps_b) AS score_won,
           least(s.maps_a, s.maps_b) AS score_lost,
           s.team_a_id AS team_a,
           s.team_b_id AS team_b,
           CASE WHEN m4.winner_id = s.team_a_id THEN s.team_b_id ELSE s.team_a_id END AS map4_loser,
           CASE WHEN s.winner_id = s.team_a_id THEN s.team_b_id ELSE s.team_a_id END AS loser
    FROM series s
    JOIN maps m4 ON m4.series_id = s.id AND m4.number = 4 AND m4.played
    WHERE s.format = 'bo5'
),
filtered AS (
    SELECT *
    FROM base
    WHERE (score_won, score_lost) IN (($1, $2), ($1, $3)) AND NOT $4 IN (team_a, team_b)
),
measured AS (
    SELECT *,
           map4_loser = loser AS measure
    FROM filtered
)
SELECT count(*) FILTER (WHERE measure) AS k,
       count(*) AS n,
       min(date) AS first_date,
       max(date) AS last_date
FROM measured;
-- params: $1 = 3 (INT), $2 = 1 (INT), $3 = 2 (INT), $4 = 1 (TEAM)
