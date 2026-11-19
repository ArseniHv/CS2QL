-- X10_veto_and_sets
-- series bo3
-- where veto[1].action = ban and veto[1].team = winner
-- measure bans(winner) = {Nuke, Train}
-- group by first_ban(loser)
WITH base AS (
    SELECT s.id AS series_id,
           s.played_on AS date,
           (SELECT v.action FROM veto_steps v WHERE v.series_id = s.id AND v.step = 1) AS veto1_action,
           (SELECT v.team_id FROM veto_steps v WHERE v.series_id = s.id AND v.step = 1) AS veto1_team,
           s.winner_id AS winner,
           CASE WHEN s.winner_id IN (s.team_a_id, s.team_b_id) AND EXISTS (SELECT 1 FROM veto_steps v WHERE v.series_id = s.id) THEN ARRAY(SELECT v.map_name FROM veto_steps v WHERE v.series_id = s.id AND v.team_id = s.winner_id AND v.action = 'ban' ORDER BY v.step) END AS bans_winner,
           CASE WHEN s.winner_id = s.team_a_id THEN s.team_b_id ELSE s.team_a_id END AS loser,
           (SELECT v.map_name FROM veto_steps v WHERE v.series_id = s.id AND v.team_id = CASE WHEN s.winner_id = s.team_a_id THEN s.team_b_id ELSE s.team_a_id END AND v.action = 'ban' ORDER BY v.step LIMIT 1) AS first_ban_loser
    FROM series s
    WHERE s.format = 'bo3'
),
filtered AS (
    SELECT *,
           veto1_action = 'ban' AND veto1_team = winner AS kept
    FROM base
),
measured AS (
    SELECT *,
           bans_winner @> ARRAY[$1, $2]::text[] AND ARRAY[$1, $2]::text[] @> bans_winner AS measure,
           first_ban_loser AS key1,
           CASE WHEN kept IS NULL AND veto1_action IS NULL THEN 'no veto step'
                WHEN kept IS NULL AND veto1_team IS NULL THEN 'no veto team'
                WHEN bans_winner IS NULL THEN 'no veto'
           END AS excluded
    FROM filtered
    WHERE kept IS NOT FALSE
)
SELECT key1,
       count(*) FILTER (WHERE excluded IS NULL AND measure) AS k,
       count(*) FILTER (WHERE excluded IS NULL) AS n,
       count(*) FILTER (WHERE excluded = 'no veto step') AS excluded_no_veto_step,
       count(*) FILTER (WHERE excluded = 'no veto team') AS excluded_no_veto_team,
       count(*) FILTER (WHERE excluded = 'no veto') AS excluded_no_veto,
       min(date) FILTER (WHERE excluded IS NULL) AS first_date,
       max(date) FILTER (WHERE excluded IS NULL) AS last_date
FROM measured
GROUP BY key1
ORDER BY key1;
-- params: $1 = Nuke (TEXT), $2 = Train (TEXT)
