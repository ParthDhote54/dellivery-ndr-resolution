CREATE TABLE ops_membership (
    tenant_id uuid NOT NULL REFERENCES tenant(id),
    principal_id uuid NOT NULL,
    role text NOT NULL CHECK (role IN ('OPS_VIEW', 'OPS_ACTION')),
    active boolean NOT NULL DEFAULT true,
    PRIMARY KEY (tenant_id, principal_id)
);

CREATE TABLE ops_read_session (
    token_hash char(64) PRIMARY KEY CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    tenant_id uuid NOT NULL,
    principal_id uuid NOT NULL,
    issued_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at timestamptz NOT NULL,
    revoked boolean NOT NULL DEFAULT false,
    FOREIGN KEY (tenant_id, principal_id) REFERENCES ops_membership(tenant_id, principal_id),
    CHECK (expires_at > issued_at AND expires_at <= issued_at + interval '8 hours')
);
