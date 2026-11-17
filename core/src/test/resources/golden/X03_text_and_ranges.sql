-- X03_text_and_ranges
-- maps bo3 where event contains "Major" and date between 2025-01-01 and 2025-12-31 and not decider measure avg margin
WITH base AS (
    SELECT m.series_id,
           s.played_on AS date,
           e.name AS event,
           m.is_decider AS decider,
           abs(m.score_a - m.score_b) AS margin
    FROM maps m
    JOIN series s ON s.id = m.series_id
    LEFT JOIN events e ON e.id = s.event_id
    WHERE m.played AND s.format = 'bo3'
),
filtered AS (
    SELECT *,
           strpos(lower(event), lower($1)) > 0 AND date BETWEEN $2 AND $3 AND NOT decider AS kept
    FROM base
),
measured AS (
    SELECT *,
           margin AS measure,
           CASE WHEN kept IS NULL AND event IS NULL THEN 'no event'
                WHEN margin IS NULL THEN 'no rounds'
           END AS excluded
    FROM filtered
    WHERE kept IS NOT FALSE
)
SELECT count(*) FILTER (WHERE excluded IS NULL) AS n,
       avg(measure) FILTER (WHERE excluded IS NULL) AS mean,
       count(*) FILTER (WHERE excluded = 'no event') AS excluded_no_event,
       count(*) FILTER (WHERE excluded = 'no rounds') AS excluded_no_rounds,
       min(date) FILTER (WHERE excluded IS NULL) AS first_date,
       max(date) FILTER (WHERE excluded IS NULL) AS last_date
FROM measured;
-- params: $1 = Major (TEXT), $2 = 2025-01-01 (DATE), $3 = 2025-12-31 (DATE)
