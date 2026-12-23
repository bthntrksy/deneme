ALTER TABLE temp_route_candidates
    ADD COLUMN node_type VARCHAR(30)
    NOT NULL DEFAULT 'ATTRACTION';

UPDATE temp_route_candidates c
SET node_type = 'MANDATORY_RESTAURANT'
FROM places p
WHERE c.place_id = p.id
  AND p.category IN ('restaurant', 'cafe');

ALTER TABLE temp_route_candidates
    ADD CONSTRAINT chk_candidate_node_type
    CHECK (
        node_type IN (
            'ATTRACTION',
            'MANDATORY_RESTAURANT'
        )
    );