-- X09_team_role_functions
-- series bo3
-- pov t = Vitality
-- where score(t) = 1-2 and opponent(t) != Spirit and elo(t) > elo(opponent(t))
-- measure Mirage in picks(t)
-- group by prev(t).score
WITH history AS (
    SELECT ts.series_id,
           ts.team_id,
           lag(ts.maps_against) OVER w AS prev_maps_against,
           lag(ts.maps_for) OVER w AS prev_maps_for
    FROM team_series ts
    WINDOW w AS (PARTITION BY ts.team_id ORDER BY ts.team_seq)
),
base AS (
    SELECT s.id AS series_id,
           s.played_on AS date,
           pov.t,
           CASE pov.t WHEN s.team_a_id THEN s.maps_a WHEN s.team_b_id THEN s.maps_b END AS score_t_for,
           CASE pov.t WHEN s.team_a_id THEN s.maps_b WHEN s.team_b_id THEN s.maps_a END AS score_t_against,
           CASE pov.t WHEN s.team_a_id THEN s.team_b_id WHEN s.team_b_id THEN s.team_a_id END AS opponent_t,
           (SELECT round(r.rating_before)::int FROM team_strength r WHERE r.series_id = s.id AND r.team_id = pov.t) AS elo_t,
           (SELECT round(r.rating_before)::int FROM team_strength r WHERE r.series_id = s.id AND r.team_id = CASE pov.t WHEN s.team_a_id THEN s.team_b_id WHEN s.team_b_id THEN s.team_a_id END) AS elo_opponent_t,
           CASE WHEN pov.t IN (s.team_a_id, s.team_b_id) AND NOT EXISTS (SELECT 1 FROM maps x WHERE x.series_id = s.id AND x.played AND NOT x.is_decider AND x.picker_team_id IS NULL) THEN ARRAY(SELECT x.map_name FROM maps x WHERE x.series_id = s.id AND x.picker_team_id = pov.t ORDER BY x.number) END AS picks_t,
           h1.prev_maps_for AS prev_t_maps_for,
           h1.prev_maps_against AS prev_t_maps_against
    FROM series s
    CROSS JOIN LATERAL (VALUES ($1)) AS pov(t)
    LEFT JOIN history h1 ON h1.series_id = s.id AND h1.team_id = pov.t
    WHERE s.format = 'bo3' AND $1 IN (s.team_a_id, s.team_b_id)
),
filtered AS (
    SELECT *,
           score_t_for = $2 AND score_t_against = $3 AND opponent_t <> $4 AND elo_t > elo_opponent_t AS kept
    FROM base
),
measured AS (
    SELECT *,
           $5 = ANY(picks_t) AS measure,
           CASE WHEN kept IS NULL AND elo_t IS NULL THEN 'no rating'
                WHEN kept IS NULL AND elo_opponent_t IS NULL THEN 'no rating'
                WHEN picks_t IS NULL THEN 'no picker'
           END AS excluded
    FROM filtered
    WHERE kept IS NOT FALSE
)
SELECT prev_t_maps_for,
       prev_t_maps_against,
       count(*) FILTER (WHERE excluded IS NULL AND measure) AS k,
       count(*) FILTER (WHERE excluded IS NULL) AS n,
       count(*) FILTER (WHERE excluded = 'no rating') AS excluded_no_rating,
       count(*) FILTER (WHERE excluded = 'no picker') AS excluded_no_picker,
       min(date) FILTER (WHERE excluded IS NULL) AS first_date,
       max(date) FILTER (WHERE excluded IS NULL) AS last_date
FROM measured
GROUP BY prev_t_maps_for, prev_t_maps_against
ORDER BY prev_t_maps_for, prev_t_maps_against;
-- params: $1 = 1 (TEAM), $2 = 1 (INT), $3 = 2 (INT), $4 = 2 (TEAM), $5 = Mirage (TEXT)
