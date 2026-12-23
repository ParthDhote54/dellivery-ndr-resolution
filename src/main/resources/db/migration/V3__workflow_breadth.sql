CREATE TABLE brand_policy (
    tenant_id uuid NOT NULL REFERENCES tenant(id),
    brand varchar(20) NOT NULL CHECK (brand IN ('STANDARD','RESTRICTED')),
    version integer NOT NULL CHECK (version > 0),
    actions varchar(100) NOT NULL,
    languages varchar(40) NOT NULL,
    tone varchar(20) NOT NULL CHECK (tone IN ('NEUTRAL','FORMAL')),
    PRIMARY KEY (tenant_id, brand, version)
);
INSERT INTO brand_policy SELECT id,'STANDARD',1,'REATTEMPT,ADDRESS,PREPAID,RTO','EN,HI,HINGLISH,TA','NEUTRAL' FROM tenant;
INSERT INTO brand_policy SELECT id,'RESTRICTED',1,'REATTEMPT,RTO','EN,HI','FORMAL' FROM tenant;

ALTER TABLE ndr_case ADD COLUMN brand varchar(20) NOT NULL DEFAULT 'STANDARD' CHECK (brand IN ('STANDARD','RESTRICTED'));
ALTER TABLE ndr_case ADD COLUMN language varchar(8) NOT NULL DEFAULT 'EN' CHECK (language IN ('EN','HI','HINGLISH','TA','UNKNOWN'));
ALTER TABLE ndr_case ADD COLUMN target_verified boolean NOT NULL DEFAULT false;
ALTER TABLE ndr_case ADD COLUMN opened_at timestamptz;
ALTER TABLE ndr_case ADD COLUMN replied_at timestamptz;
ALTER TABLE ndr_case ADD COLUMN reminder_at timestamptz;
ALTER TABLE ndr_case ADD COLUMN due_at timestamptz;
ALTER TABLE ndr_case ADD COLUMN clarifications integer NOT NULL DEFAULT 0 CHECK (clarifications BETWEEN 0 AND 2);
CREATE INDEX due_cases ON ndr_case(tenant_id,due_at) WHERE due_at IS NOT NULL;

ALTER TABLE schedule_choice ALTER COLUMN delivery_date DROP NOT NULL;
ALTER TABLE schedule_choice ALTER COLUMN slot DROP NOT NULL;
ALTER TABLE schedule_choice ADD COLUMN kind varchar(16) NOT NULL DEFAULT 'REATTEMPT' CHECK (kind IN ('REATTEMPT','ADDRESS','PREPAID','RTO'));
ALTER TABLE schedule_choice ADD COLUMN protected_body text;
ALTER TABLE schedule_choice ADD COLUMN policy_version integer NOT NULL DEFAULT 1;
ALTER TABLE schedule_choice ADD CONSTRAINT valid_choice CHECK (
    (kind='REATTEMPT' AND delivery_date IS NOT NULL AND slot IS NOT NULL AND protected_body IS NULL)
    OR (kind='ADDRESS' AND delivery_date IS NULL AND slot IS NULL AND protected_body IS NOT NULL)
    OR (kind IN ('PREPAID','RTO') AND delivery_date IS NULL AND slot IS NULL AND protected_body IS NULL)
);
ALTER TABLE shipment_action ALTER COLUMN canonical_body TYPE text;
ALTER TABLE shipment_action ADD COLUMN kind varchar(16) NOT NULL DEFAULT 'REATTEMPT' CHECK (kind IN ('REATTEMPT','ADDRESS','PREPAID','RTO'));
ALTER TABLE shipment_action ADD COLUMN policy_version integer NOT NULL DEFAULT 1;
ALTER TABLE shipment_action ADD COLUMN after_sha256 char(64);
ALTER TABLE shipment_action ADD COLUMN launch_token uuid;

CREATE TABLE opt_out_obligation (
    tenant_id uuid NOT NULL,
    shipment_id uuid NOT NULL,
    id uuid NOT NULL,
    state varchar(12) NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING','SENDING','HELD','VERIFIED','INCIDENT')),
    reason varchar(40) NOT NULL DEFAULT 'SUPPRESSION_REQUIRED',
    before_count integer,
    before_sha256 char(64),
    after_sha256 char(64),
    read_token uuid,
    read_until timestamptz,
    launch_token uuid,
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(tenant_id,shipment_id),
    UNIQUE(tenant_id,id),
    FOREIGN KEY(tenant_id,shipment_id) REFERENCES shipment(tenant_id,id)
);
INSERT INTO opt_out_obligation(tenant_id,shipment_id,id)
    SELECT s.tenant_id,s.id,gen_random_uuid() FROM shipment s
    JOIN contact_guard g ON (g.tenant_id,g.id)=(s.tenant_id,s.contact_id)
    WHERE g.suppressed;

CREATE TABLE participant_session (
    token_hash char(64) PRIMARY KEY,
    tenant_id uuid NOT NULL,
    case_id uuid NOT NULL,
    purpose varchar(12) NOT NULL CHECK (purpose IN ('CUSTOMER','EVALUATOR')),
    expires_at timestamptz NOT NULL,
    revoked boolean NOT NULL DEFAULT false,
    FOREIGN KEY (tenant_id,case_id) REFERENCES ndr_case(tenant_id,id)
);
CREATE INDEX participant_case ON participant_session(tenant_id,case_id,purpose);

ALTER TABLE tms_budget ADD COLUMN launch_owner uuid;
ALTER TABLE tms_budget ADD COLUMN recovery_scope char(64);
ALTER TABLE tms_budget ADD COLUMN reserved_at timestamptz;
ALTER TABLE tms_budget ADD COLUMN total_starts bigint NOT NULL DEFAULT 0;
ALTER TABLE tms_budget ADD COLUMN feed_wait_until timestamptz;
ALTER TABLE tms_budget ADD COLUMN interactive_wait_until timestamptz;
ALTER TABLE tms_budget ADD COLUMN last_feed_at timestamptz;
ALTER TABLE tms_budget ADD COLUMN last_interactive_at timestamptz;
CREATE TABLE budget_recovery (
    key_fingerprint char(64) NOT NULL REFERENCES tms_budget(key_fingerprint),
    previous_token uuid NOT NULL,
    previous_owner uuid NOT NULL,
    recovered_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(key_fingerprint,previous_token)
);
CREATE INDEX case_scope_queue ON ndr_case(tenant_id,brand,reason,observed_at);
