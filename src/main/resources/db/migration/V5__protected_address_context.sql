ALTER TABLE ndr_case ADD COLUMN source_city_ciphertext text;
ALTER TABLE ndr_case ADD COLUMN source_city_digest char(64);
ALTER TABLE ndr_case ADD COLUMN address_draft_ciphertext text;
ALTER TABLE ndr_case ADD COLUMN recap_scope char(64);
ALTER TABLE shipment_action ADD COLUMN consent_scope char(64);
ALTER TABLE ndr_case ADD CONSTRAINT source_city_protected_pair CHECK (
    (source_city_ciphertext IS NULL AND source_city_digest IS NULL)
    OR (source_city_ciphertext IS NOT NULL AND source_city_digest IS NOT NULL)
);
