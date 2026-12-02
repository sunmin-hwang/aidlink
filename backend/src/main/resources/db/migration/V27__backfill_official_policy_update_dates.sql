-- Unchanged payloads skip normalization, so recover the official date already
-- retained in the latest raw version. Never substitute collection/creation time.
-- A Korean start-of-day instant encodes a date, not an observed update time.
WITH latest AS (
    SELECT DISTINCT ON (external_id) external_id, raw_payload
    FROM raw_policy WHERE source = 'GOV24'
    ORDER BY external_id, collected_at DESC, id DESC
), dates AS (
    SELECT external_id, coalesce(
        nullif(btrim(raw_payload->>'수정일시'), ''),
        nullif(btrim(raw_payload->>'수정일'), ''),
        nullif(btrim(raw_payload->>'updatedAt'), '')
    ) AS official_date FROM latest
), valid AS (
    SELECT external_id, CASE
        WHEN official_date ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$'
             AND pg_input_is_valid(official_date, 'date')
        THEN official_date::date::timestamp AT TIME ZONE 'Asia/Seoul'
        ELSE NULL END AS updated_at
    FROM dates
)
UPDATE policy p SET source_updated_at = v.updated_at
FROM valid v
WHERE p.external_id = 'GOV24:' || v.external_id
  AND p.source_updated_at IS NULL AND v.updated_at IS NOT NULL;
