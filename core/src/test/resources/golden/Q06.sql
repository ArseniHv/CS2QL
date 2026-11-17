-- Q06
-- maps where teams = {Vitality, Spirit} and date >= 2025-01-01
-- measure winner = Vitality
-- group by name
WITH base AS (
    SELECT m.series_id,
           s.played_on AS date,
           s.team_a_id AS team_a,
           s.team_b_id AS team_b,
           m.winner_id AS winner,
           m.map_name AS name
    FROM maps m
    JOIN series s ON s.id = m.series_id
    WHERE m.played
),
filtered AS (
    SELECT *
    FROM base
    WHERE ((team_a = $1 AND team_b = $2) OR (team_a = $2 AND team_b = $1)) AND date >= $3
),
measured AS (
    SELECT *,
           winner = $1 AS measure
    FROM filtered
)
SELECT name,
       count(*) FILTER (WHERE measure) AS k,
       count(*) AS n,
       min(date) AS first_date,
       max(date) AS last_date
FROM measured
GROUP BY name
ORDER BY name;
-- params: $1 = 1 (TEAM), $2 = 2 (TEAM), $3 = 2025-01-01 (DATE)
