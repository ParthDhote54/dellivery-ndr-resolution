-- A corrected address or payment mode does not book a new visit. A distinct later,
-- explicitly confirmed booking may follow either outcome while the shipment guard stays in force.
DROP INDEX one_verified_case_action;
CREATE UNIQUE INDEX one_verified_case_action_kind ON shipment_action(tenant_id,case_id,kind)
    WHERE state='VERIFIED';
