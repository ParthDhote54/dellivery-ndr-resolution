-- Conversational context scoped to an expiring customer grant. This is not consent.
ALTER TABLE participant_session ADD COLUMN proposed_day date;
ALTER TABLE participant_session ADD COLUMN proposed_day_revision integer;
ALTER TABLE participant_session ADD COLUMN last_fact varchar(12) CHECK (last_fact IN ('COD','RTO','IST'));
ALTER TABLE participant_session ADD CONSTRAINT participant_schedule_draft_shape CHECK (
    (proposed_day IS NULL AND proposed_day_revision IS NULL)
    OR (purpose = 'CUSTOMER' AND proposed_day IS NOT NULL AND proposed_day_revision >= 0
        AND proposed_day_revision IS NOT NULL)
);
