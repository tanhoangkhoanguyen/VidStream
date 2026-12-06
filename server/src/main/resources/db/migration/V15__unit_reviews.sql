-- Each unit's final label (#124): its latest valid annotation (Label Studio's updated_at), or none
-- yet. Deleting the final one falls back to the one before. annotators: everyone VidStream knows
-- who labeled it, valid or not.
CREATE VIEW unit_reviews AS
SELECT u.id AS unit_id,
       final.id AS final_annotation_id,
       CASE WHEN final.id IS NULL THEN 'AWAITING' ELSE 'LABELED' END AS status,
       ARRAY(SELECT DISTINCT a.user_id FROM annotations a
             WHERE a.unit_id = u.id AND a.user_id IS NOT NULL ORDER BY a.user_id) AS annotators
FROM units u
LEFT JOIN LATERAL (
  SELECT a.id FROM annotations a
  WHERE a.unit_id = u.id AND a.invalid_reason IS NULL
  ORDER BY a.updated_at DESC, a.id DESC
  LIMIT 1
) final ON true;
