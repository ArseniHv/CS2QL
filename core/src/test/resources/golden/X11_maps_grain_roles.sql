-- X11_maps_grain_roles
-- maps bo3
-- pov t = weaker
-- where not decider
-- measure avg rounds(t)
-- group by picker = t
WITH base AS (
    SELECT m.series_id,
           s.played_on AS date,
           pov.t,
           m.is_decider AS decider,
           CASE pov.t WHEN s.team_a_id THEN m.score_a WHEN s.team_b_id THEN m.score_b END AS rounds_t,
           m.picker_team_id AS picker
    FROM maps m
    JOIN series s ON s.id = m.series_id
    LEFT JOIN team_strength ra ON ra.series_id = s.id AND ra.team_id = s.team_a_id
    LEFT JOIN team_strength rb ON rb.series_id = s.id AND rb.team_id = s.team_b_id
    CROSS JOIN LATERAL (VALUES (CASE WHEN ra.rating_before < rb.rating_before THEN s.team_a_id WHEN rb.rating_before < ra.rating_before THEN s.team_b_id END)) AS pov(t)
    WHERE m.played AND s.format = 'bo3'
),
filtered AS (
    SELECT *,
           NOT decider AS kept
    FROM base
),
measured AS (
    SELECT *,
           rounds_t AS measure,
           picker = t AS key1,
           CASE WHEN t IS NULL THEN 'no weaker team'
                WHEN rounds_t IS NULL THEN 'no rounds'
           END AS excluded
    FROM filtered
    WHERE kept IS NOT FALSE
)
SELECT key1,
       count(*) FILTER (WHERE excluded IS NULL) AS n,
       avg(measure) FILTER (WHERE excluded IS NULL) AS mean,
       count(*) FILTER (WHERE excluded = 'no weaker team') AS excluded_no_weaker_team,
       count(*) FILTER (WHERE excluded = 'no rounds') AS excluded_no_rounds,
       min(date) FILTER (WHERE excluded IS NULL) AS first_date,
       max(date) FILTER (WHERE excluded IS NULL) AS last_date
FROM measured
GROUP BY key1
ORDER BY key1;
-- params: none
