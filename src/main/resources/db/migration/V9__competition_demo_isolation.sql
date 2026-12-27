ALTER TABLE demo_tenant
    ADD COLUMN judge_host_tenant uuid REFERENCES demo_tenant(tenant_id),
    ADD COLUMN judge_created_at timestamptz,
    ADD CONSTRAINT demo_judge_scope CHECK (
        (judge_host_tenant IS NULL AND judge_created_at IS NULL)
        OR (judge_host_tenant IS NOT NULL AND judge_host_tenant <> tenant_id AND judge_created_at IS NOT NULL)
    );

CREATE INDEX demo_judge_issuance ON demo_tenant(judge_host_tenant, judge_created_at)
    WHERE judge_host_tenant IS NOT NULL;

ALTER TABLE ops_read_session ADD COLUMN competition boolean NOT NULL DEFAULT false;
CREATE INDEX ops_competition_issuance ON ops_read_session(tenant_id, issued_at) WHERE competition;
