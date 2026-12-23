CREATE TABLE contact_guard (
    tenant_id uuid NOT NULL REFERENCES tenant(id),
    id uuid NOT NULL,
    suppressed boolean NOT NULL DEFAULT false,
    PRIMARY KEY (tenant_id, id)
);

CREATE TABLE shipment (
    tenant_id uuid NOT NULL REFERENCES tenant(id),
    id uuid NOT NULL,
    synthetic_awb varchar(26) NOT NULL CHECK (synthetic_awb ~ '^SYN-[0-9]{1,20}$'),
    contact_id uuid,
    PRIMARY KEY (tenant_id, id),
    UNIQUE (tenant_id, synthetic_awb),
    FOREIGN KEY (tenant_id, contact_id) REFERENCES contact_guard(tenant_id, id)
);

CREATE TABLE ndr_case (
    tenant_id uuid NOT NULL,
    id uuid NOT NULL,
    shipment_id uuid NOT NULL,
    source_id uuid NOT NULL,
    failed_attempt integer NOT NULL CHECK (failed_attempt > 0),
    reason varchar(40) NOT NULL,
    observed_at timestamptz NOT NULL,
    revision integer NOT NULL DEFAULT 0,
    owner_epoch integer NOT NULL DEFAULT 0,
    PRIMARY KEY (tenant_id, id),
    UNIQUE (tenant_id, source_id),
    UNIQUE (tenant_id, shipment_id, failed_attempt),
    UNIQUE (tenant_id, id, shipment_id),
    FOREIGN KEY (tenant_id, shipment_id) REFERENCES shipment(tenant_id, id)
);

CREATE TABLE intake_scan (
    tenant_id uuid NOT NULL REFERENCES tenant(id),
    id uuid NOT NULL,
    state varchar(12) NOT NULL CHECK (state IN ('RUNNING', 'COMPLETE', 'DRIFT')),
    next_page integer NOT NULL DEFAULT 1 CHECK (next_page > 0),
    expected_total integer,
    seen integer NOT NULL DEFAULT 0,
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (tenant_id, id)
);
CREATE UNIQUE INDEX one_running_scan ON intake_scan (tenant_id) WHERE state = 'RUNNING';

CREATE TABLE scan_member (
    tenant_id uuid NOT NULL,
    scan_id uuid NOT NULL,
    case_id uuid NOT NULL,
    PRIMARY KEY (tenant_id, scan_id, case_id),
    FOREIGN KEY (tenant_id, scan_id) REFERENCES intake_scan(tenant_id, id),
    FOREIGN KEY (tenant_id, case_id) REFERENCES ndr_case(tenant_id, id)
);
CREATE INDEX scan_memberships_by_case ON scan_member (tenant_id, case_id, scan_id);

CREATE TABLE schedule_choice (
    tenant_id uuid NOT NULL,
    case_id uuid NOT NULL,
    revision integer NOT NULL,
    delivery_date date NOT NULL,
    slot varchar(12) NOT NULL CHECK (slot IN ('MORNING','AFTERNOON','EVENING')),
    PRIMARY KEY (tenant_id, case_id, revision),
    FOREIGN KEY (tenant_id, case_id) REFERENCES ndr_case(tenant_id, id)
);

CREATE TABLE shipment_action (
    tenant_id uuid NOT NULL,
    id uuid NOT NULL,
    case_id uuid NOT NULL,
    shipment_id uuid NOT NULL,
    revision integer NOT NULL,
    owner_epoch integer NOT NULL,
    consent_command uuid NOT NULL,
    consent_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    state varchar(12) NOT NULL CHECK (state IN ('PENDING','SENDING','HELD','VERIFIED','INCIDENT','CANCELLED','REJECTED')),
    reason varchar(40) NOT NULL,
    canonical_body varchar(180) NOT NULL,
    body_sha256 char(64) NOT NULL,
    before_count integer,
    before_sha256 char(64),
    send_reserved_at timestamptz,
    verified_at timestamptz,
    evidence_count integer,
    read_token uuid,
    read_until timestamptz,
    PRIMARY KEY (tenant_id, id),
    UNIQUE (tenant_id, case_id, revision),
    FOREIGN KEY (tenant_id, case_id, shipment_id) REFERENCES ndr_case(tenant_id, id, shipment_id),
    FOREIGN KEY (tenant_id, case_id, revision) REFERENCES schedule_choice(tenant_id, case_id, revision)
);
CREATE UNIQUE INDEX one_active_shipment_action ON shipment_action (tenant_id, shipment_id)
    WHERE state IN ('PENDING','SENDING','HELD','INCIDENT');
CREATE UNIQUE INDEX one_verified_case_action ON shipment_action (tenant_id, case_id)
    WHERE state = 'VERIFIED';

CREATE TABLE case_timeline (
    tenant_id uuid NOT NULL,
    case_id uuid NOT NULL,
    sequence bigint GENERATED ALWAYS AS IDENTITY,
    command_id uuid,
    event varchar(40) NOT NULL,
    revision integer NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (tenant_id, case_id, sequence),
    UNIQUE (tenant_id, case_id, command_id),
    FOREIGN KEY (tenant_id, case_id) REFERENCES ndr_case(tenant_id, id)
);

CREATE TABLE tms_budget (
    key_fingerprint char(64) PRIMARY KEY,
    tenant_id uuid NOT NULL REFERENCES tenant(id),
    in_flight uuid,
    not_before timestamptz NOT NULL DEFAULT '-infinity'
);
CREATE TABLE tms_start (
    key_fingerprint char(64) REFERENCES tms_budget(key_fingerprint),
    token uuid NOT NULL,
    started_at timestamptz NOT NULL,
    PRIMARY KEY (key_fingerprint, token)
);
CREATE INDEX starts_by_key_time ON tms_start (key_fingerprint, started_at);
