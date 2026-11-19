-- Q18
-- series
-- pov t = Spirit
-- measure count
-- group by first_ban(t)
WITH base AS (
    SELECT s.id AS series_id,
           s.played_on AS date,
           pov.t,
           (SELECT v.map_name FROM veto_steps v WHERE v.series_id = s.id AND v.team_id = pov.t AND v.action = 'ban' ORDER BY v.step LIMIT 1) AS first_ban_t
    FROM series s
    CROSS JOIN LATERAL (VALUES ($1)) AS pov(t)
    WHERE $1 IN (s.team_a_id, s.team_b_id)
),
measured AS (
    SELECT *,
           first_ban_t AS key1
    FROM base
)
SELECT key1,
       count(*) AS n,
       min(date) AS first_date,
       max(date) AS last_date
FROM measured
GROUP BY key1
ORDER BY key1;
-- params: $1 = 2 (TEAM)
