-- X01_where_gap
-- series bo3 where lan and tier in {S, A} measure winner = map[1].winner
WITH base AS (
    SELECT s.id AS series_id,
           s.played_on AS date,
           e.is_lan AS lan,
           e.tier,
           s.winner_id AS winner,
           m1.winner_id AS map1_winner
    FROM series s
    JOIN maps m1 ON m1.series_id = s.id AND m1.number = 1 AND m1.played
    LEFT JOIN events e ON e.id = s.event_id
    WHERE s.format = 'bo3'
),
filtered AS (
    SELECT *,
           lan AND tier IN ($1, $2) AS kept
    FROM base
),
measured AS (
    SELECT *,
           winner = map1_winner AS measure,
           CASE WHEN kept IS NULL AND lan IS NULL THEN 'no LAN flag'
                WHEN kept IS NULL AND tier IS NULL THEN 'no tier'
           END AS excluded
    FROM filtered
    WHERE kept IS NOT FALSE
)
SELECT count(*) FILTER (WHERE excluded IS NULL AND measure) AS k,
       count(*) FILTER (WHERE excluded IS NULL) AS n,
       count(*) FILTER (WHERE excluded = 'no LAN flag') AS excluded_no_lan_flag,
       count(*) FILTER (WHERE excluded = 'no tier') AS excluded_no_tier,
       min(date) FILTER (WHERE excluded IS NULL) AS first_date,
       max(date) FILTER (WHERE excluded IS NULL) AS last_date
FROM measured;
-- params: $1 = S (TEXT), $2 = A (TEXT)
