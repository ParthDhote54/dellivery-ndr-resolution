-- Isolated test-only delivery authority. No official AWB or provider credential is accepted.
CREATE TABLE demo_tenant (
    tenant_id uuid PRIMARY KEY REFERENCES tenant(id)
);

CREATE TABLE demo_shipment (
    tenant_id uuid NOT NULL REFERENCES demo_tenant(tenant_id),
    awb varchar(26) NOT NULL CHECK (awb ~ '^SYN-[0-9]{1,20}$'),
    source_id uuid NOT NULL,
    contact_id uuid NOT NULL,
    reason text NOT NULL CHECK (reason IN ('CUSTOMER_NOT_REACHABLE','FUTURE_DELIVERY_REQUESTED','ADDRESS_ISSUE','COD_NOT_READY','CUSTOMER_REFUSED')),
    language text NOT NULL CHECK (language IN ('EN','HI','HINGLISH','TA')),
    brand text NOT NULL CHECK (brand IN ('STANDARD','RESTRICTED')),
    observed_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    booked_date date,
    booked_slot text CHECK (booked_slot IN ('morning','afternoon','evening')),
    payment_mode text NOT NULL DEFAULT 'COD' CHECK (payment_mode IN ('COD','PREPAID')),
    returned boolean NOT NULL DEFAULT false,
    opted_out boolean NOT NULL DEFAULT false,
    address_digest char(64) NOT NULL CHECK (address_digest ~ '^[0-9a-f]{64}$'),
    PRIMARY KEY (tenant_id, awb),
    UNIQUE (tenant_id, source_id),
    CHECK ((booked_date IS NULL) = (booked_slot IS NULL))
);

CREATE TABLE demo_effect (
    tenant_id uuid NOT NULL,
    awb varchar(26) NOT NULL,
    id uuid NOT NULL,
    request_id uuid NOT NULL,
    kind text NOT NULL CHECK (kind IN ('REATTEMPT','ADDRESS','PREPAID','RTO','OPT_OUT')),
    body_digest char(64) NOT NULL CHECK (body_digest ~ '^[0-9a-f]{64}$'),
    delivery_date date,
    slot text CHECK (slot IN ('morning','afternoon','evening')),
    sequence bigint GENERATED ALWAYS AS IDENTITY,
    PRIMARY KEY (tenant_id, id),
    UNIQUE (tenant_id, request_id),
    UNIQUE (tenant_id, awb, kind),
    FOREIGN KEY (tenant_id, awb) REFERENCES demo_shipment(tenant_id, awb),
    CHECK ((kind='REATTEMPT' AND delivery_date IS NOT NULL AND slot IS NOT NULL) OR
           (kind<>'REATTEMPT' AND delivery_date IS NULL AND slot IS NULL))
);
