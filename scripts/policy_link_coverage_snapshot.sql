SELECT COALESCE(jsonb_agg(to_jsonb(snapshot) ORDER BY external_id), '[]'::jsonb)
FROM (
    SELECT p.id, p.external_id, p.name, p.provider, p.lifecycle_status,
           p.application_url, p.source_url, p.verified_source_url,
           p.source_link_published_usable,
           latest.collected_at AS raw_collected_at,
           latest.raw_payload ->> '온라인신청사이트URL' AS raw_application_url,
           latest.raw_payload ->> '상세조회URL' AS raw_detail_url
    FROM policy p
    LEFT JOIN LATERAL (
        SELECT collected_at, raw_payload
        FROM raw_policy
        WHERE source = 'GOV24' AND external_id = substring(p.external_id FROM 7)
        ORDER BY collected_at DESC, id DESC
        LIMIT 1
    ) latest ON p.external_id LIKE 'GOV24:%'
) snapshot;
