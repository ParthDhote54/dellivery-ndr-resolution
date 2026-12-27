# Architecture and recovery

The Java 21 Spring Boot application packages a React/TypeScript UI with a PostgreSQL authority. JDBC, Flyway and explicit transaction templates own persistence. Controllers authenticate and delegate. `ConversationPolicy`, `NaturalConversation`, `SchedulingPolicy`, `Language` and `ActionChoice` interpret bounded input. `Reschedule` owns consent, revision and dispatch. `Intake` stages feed observations. `CaseStore` and `Desk` read scoped state, and `BrandPolicies` narrows permitted behavior. `ParticipantSessions` binds identity to a case and current recap. `EvaluatorController` uses the shared service. `TmsPort` defines the boundary for the loopback client and hosted simulator. The official read probe is separate.

## Transaction boundary

1. Lock current contact, case and shipment state in consistent order. Capture current revision, authorization and canonical choice in durable storage. A changed choice invalidates consent.
2. Reserve quota and shipment effect identity. The persisted request key and exact body remain immutable. Stop or owner fencing before wire authorization cancels unsent work.
3. Perform network operations outside the SQL transaction. A possible send remains uncertain even when the response is lost. Never automatically recreate a key or replay an ambiguous write.
4. Read back shipment and attributable history independently. Verify the exact logical effect count and fields or retain a hold/incident. A matching slot alone is insufficient.
5. STOP is durable contact-scope suppression. Opt-out synchronization is separately recorded; outstanding remote effects do not clear local suppression. Reminders and humans must respect suppression.

The shared PostgreSQL budget reserves all TMS starts per credential fingerprint; local process ownership fences crash recovery. Hosted replacement cannot infer death from a missing ephemeral lock. Preserve unresolved reservations and effects until independently reviewed. No privileged recovery route bypasses policy.

## Configuration and security

The default profile exposes only health. The local controlled mode uses a loopback adapter and distinct synthetic grants. The hosted health profile requires verified TLS to PostgreSQL and separate migration/runtime roles. The optional hosted synthetic demo uses a dedicated tenant, seven base fixtures, and an opt-in append-only fixture batch. It uses expiring hashed operator grants, scoped customer tokens and same-origin requests. Hosted participant chat has no provider dependency. Official evaluator access remains off. Raw address is encrypted in intent and draft storage. Logs and the desk are masked.

The failure vocabulary distinguishes validation, rejection, uncertain dispatch, held reconciliation and verified effects. Process readiness reflects DB baseline and connection availability. A health response does not establish feed freshness or delivery outcomes. Preserve DB backups and stable protection keys; test restores privately, verify migrations and evidence counts, and fence old instances before rollout. No automatic schema reset or rollback to old suppression state.

For measurement definitions and proposed cohort analysis see [Discovery](docs/discovery.md). For hosted constraints see [Hosting](docs/hosting.md).

## Competition access and release boundary

The current [judge-access application revision](https://github.com/ParthDhote54/dellivery-ndr-resolution/tree/6fab9063035ed136b06ee083948286a33cfba827) adds a synthetic-only access flow. `HostedJudgeDemo` provisions separate credential scopes: Operations receives read-only `OPS_VIEW` access to the shared synthetic desk, while Customer Chat receives an expiring participant grant on a fresh, isolated synthetic tenant and case. Flyway V9 introduces isolation metadata and issuance accounting. The private competition code is supplied out of band; no credential is embedded here. Judge chat effects are intentionally separate from the shared queue.

Participant conversation is local and bounded; external model inference, official TMS writes and public official evaluator access remain disabled. Same-day delivery is gated pending confirmed IST cutoff policy. Verified simulator effects record courier instructions, not physical deliveries, payment receipts or actual RTO reductions.

See [judge walkthrough](docs/judge-guide.md), [verification and exact release revisions](docs/verification.md), [business impact](docs/business-impact.md), and the [public acceptance matrix](docs/acceptance-55.csv). The complete setup and reproduction instructions are in [README](README.md).

## System context and request flow

```mermaid
flowchart TD
    subgraph Browser["React / TypeScript (same-origin)"]
        O["Operations portal"]
        C["Customer chat"]
    end
    E["Evaluator HTTP contract (inactive on hosted demo)"]
    O --> H["HostedDemoController / role-scoped grants"]
    C --> P["ParticipantSessions / tenant-case scope"]
    H --> J["HostedJudgeDemo"]
    J --> P
    H --> D["Desk / CaseStore / Intake"]
    P --> W["Reschedule workflow"]
    E -.-> W
    W --> L["Language / NaturalConversation / ConversationPolicy"]
    L --> S["SchedulingPolicy / BrandPolicies / ActionChoice"]
    S --> F["Revision consent + ownership / STOP fence"]
    F --> X["Quota, immutable request and dispatch"]
    X --> T["TmsPort"]
    T --> M["SyntheticDemoTms / local loopback double"]
    T -.-> A["HttpTms loopback client / separate official read probe"]
    X --> V["Independent effect read-back / reconcile"]
    M --> V
    A -.-> V
    D --> DB[("PostgreSQL / Flyway")]
    J --> DB
    F --> DB
    V --> DB
    V --> R["Verified / held / rejected / incident"]
    R --> C
    R --> O
```

The read-only judge dashboard and isolated judge chat intentionally do not share a mutable case. The arrows show logical responsibilities, not microservices; the application runs as a single packaged Spring Boot process, with PostgreSQL as the durable authority. The official TMS and evaluator paths are not active on the hosted service.

## Data model (logical relationship diagram)

The following subset uses actual table names from Flyway V1–V9. Each case, shipment, choice and action uses the tenant-scoped composite identity from the migrations; arrows summarize foreign-key relationships rather than every column or constraint.

```mermaid
erDiagram
    TENANT ||--o{ CONTACT_GUARD : owns
    TENANT ||--o{ SHIPMENT : owns
    CONTACT_GUARD o|--o{ SHIPMENT : protects
    SHIPMENT ||--o{ NDR_CASE : failed_attempts
    NDR_CASE ||--o{ SCHEDULE_CHOICE : revisions
    SCHEDULE_CHOICE ||--o| SHIPMENT_ACTION : authorizes
    NDR_CASE ||--o{ SHIPMENT_ACTION : tracks
    NDR_CASE ||--o{ CASE_TIMELINE : records
    NDR_CASE ||--o{ PARTICIPANT_SESSION : scopes
    SHIPMENT ||--o| OPT_OUT_OBLIGATION : synchronizes
    TENANT ||--o{ BRAND_POLICY : versions
    TENANT ||--o{ INTAKE_SCAN : tracks
    INTAKE_SCAN ||--o{ SCAN_MEMBER : contains
    NDR_CASE ||--o{ SCAN_MEMBER : observed
    TENANT ||--o{ OPS_MEMBERSHIP : authorizes
    OPS_MEMBERSHIP ||--o{ OPS_READ_SESSION : issues
    TENANT ||--o| DEMO_TENANT : synthetic_scope
    DEMO_TENANT o|--o{ DEMO_TENANT : provisions_judge_scope
    DEMO_TENANT ||--o{ DEMO_SHIPMENT : owns
    DEMO_SHIPMENT ||--o{ DEMO_EFFECT : records
    TENANT ||--o{ TMS_BUDGET : owns
    TMS_BUDGET ||--o{ TMS_START : records
    TMS_BUDGET ||--o{ BUDGET_RECOVERY : audits
    TENANT {
        uuid id PK
    }
    CONTACT_GUARD {
        uuid tenant_id PK,FK
        uuid id PK
        boolean suppressed
    }
    SHIPMENT {
        uuid tenant_id PK,FK
        uuid id PK
        uuid contact_id FK
        varchar synthetic_awb
    }
    NDR_CASE {
        uuid tenant_id PK,FK
        uuid id PK
        uuid shipment_id FK
        uuid source_id
        int failed_attempt
    }
    INTAKE_SCAN {
        uuid tenant_id PK,FK
        uuid id PK
    }
    SCAN_MEMBER {
        uuid tenant_id PK,FK
        uuid scan_id PK,FK
        uuid case_id PK,FK
    }
    SCHEDULE_CHOICE {
        uuid tenant_id PK,FK
        uuid case_id PK,FK
        int revision PK
    }
    SHIPMENT_ACTION {
        uuid tenant_id PK,FK
        uuid id PK
        uuid case_id FK
        uuid shipment_id FK
        int revision FK
    }
    CASE_TIMELINE {
        uuid tenant_id PK,FK
        uuid case_id PK,FK
        bigint sequence PK
    }
    OPT_OUT_OBLIGATION {
        uuid tenant_id PK,FK
        uuid shipment_id PK,FK
    }
    BRAND_POLICY {
        uuid tenant_id PK,FK
        text brand PK
        int version PK
    }
    PARTICIPANT_SESSION {
        char token_hash PK
        uuid tenant_id FK
        uuid case_id FK
        timestamptz expires_at
    }
    OPS_MEMBERSHIP {
        uuid tenant_id PK,FK
        uuid principal_id PK
    }
    OPS_READ_SESSION {
        char token_hash PK
        uuid tenant_id FK
        uuid principal_id FK
        boolean competition
    }
    DEMO_TENANT {
        uuid tenant_id PK,FK
        uuid judge_host_tenant FK
    }
    DEMO_SHIPMENT {
        uuid tenant_id PK,FK
        varchar awb PK
        uuid source_id
    }
    DEMO_EFFECT {
        uuid tenant_id PK,FK
        uuid id PK
        varchar awb FK
        uuid request_id
    }
    TMS_BUDGET {
        char key_fingerprint PK
        uuid tenant_id FK
    }
    TMS_START {
        char key_fingerprint PK,FK
        uuid token PK
    }
    BUDGET_RECOVERY {
        char key_fingerprint PK,FK
        uuid previous_token PK
    }
```

| Entity / migration | Key invariants and purpose |
| --- | --- |
| `tenant`, `contact_guard`, `shipment` (V1–V2) | Tenant-scoped shipment identity; contact-level durable suppression; unique synthetic AWB within tenant. |
| `ndr_case`, `intake_scan`, `scan_member` (V2) | Separate failures per shipment and attempt; unique source event; resumable scan membership. |
| `schedule_choice`, `shipment_action` (V2–V5) | Tenant, case and revision bind consent to immutable action; unique action per case/revision; protected address context and effect identity. |
| `case_timeline`, `opt_out_obligation`, `brand_policy` (V2–V3) | Ordered masked evidence, independent opt-out synchronization, versioned brand authorization. |
| `participant_session`, `ops_membership`, `ops_read_session` (V3, V6, V8–V9) | Hashed expiring credentials; tenant/case/purpose authorization; competition-flagged read sessions; isolated customer scheduling drafts. |
| `tms_budget`, `tms_start`, `budget_recovery` (V2–V3) | Durable key-scoped pacing, in-flight and crash recovery records. |
| `demo_tenant`, `demo_shipment`, `demo_effect` (V7, V9) | Independent synthetic ledger; unique request/effect identity; judge tenant separation and issuance accounting. |

Source: [versioned SQL migrations](src/main/resources/db/migration). Schema changes use forward-only migrations; no judge operation changes the shared historical queue.

The nullable shipment contact and nullable judge parent are optional relationships. The action links to the case through `(tenant_id, case_id, shipment_id)` and to the choice through `(tenant_id, case_id, revision)`. V4 makes verified effects unique per case and action kind while retaining at most one active action per shipment. V7 makes simulator effects unique by tenant and request and by tenant, AWB and kind.

## Customer resolution

```mermaid
sequenceDiagram
    actor Customer
    participant UI as React chat
    participant API as HostedDemoController
    participant W as Reschedule
    participant DB as PostgreSQL
    participant T as SyntheticDemoTms
    Customer->>UI: Describe a preferred delivery window
    UI->>API: Scoped turn and command ID
    API->>W: Resolve current participant and interpret
    W->>DB: Record valid revision and exact recap
    W-->>Customer: Show current recap
    Customer->>UI: Confirm current recap
    UI->>W: Current confirmation through scoped API
    W->>DB: Validate consent and reserve immutable intent
    W->>T: Submit reserved action
    W->>T: Independently read shipment and effect history
    alt One attributable effect
        W->>DB: Record verified outcome
        W-->>Customer: Report recorded instruction
    else Ambiguous or missing proof
        W->>DB: Retain hold or incident
        W-->>Customer: Show pending verification
    end
```

React holds scoped sessions in memory, requests a case snapshot after a turn, and presents the server’s recap and evidence. The controller uses the stored language and bounded local interpretation. Brand and IST rules validate candidate fields. A correction creates a new revision or invalidates the previous draft. A matching acknowledgement only authorizes the current recap. The application stops generating replies on STOP and enforces suppression before reminders and human outreach.

## Operations and escalation

```mermaid
sequenceDiagram
    actor Reviewer
    actor Operator
    participant Desk as Operations API
    participant W as Reschedule
    participant DB as PostgreSQL
    participant T as TMS port
    Reviewer->>Desk: Open filtered queue and case history
    Desk->>DB: Read scoped cases and masked evidence
    DB-->>Reviewer: Current states and verification timestamps
    Operator->>Desk: Claim using expected owner epoch
    Desk->>W: Check action grant and ownership
    W->>DB: Advance epoch and fence unsent automation
    Operator->>Desk: Request reconciliation for held intent
    Desk->>W: Preserve stored request identity
    W->>T: Read authoritative history
    W->>DB: Verify one attributable effect or retain hold
```

Judge access can view shared synthetic cases. An authorized staff operator can claim a case and reconcile a hold. A direct human request or repeated ambiguity can move a case out of automated ownership. Controlled reminder processing allows one reminder before handoff.

## Authentication and authorization

```mermaid
flowchart TD
    Entry["Select portal and enter private judge code"] --> Code["HostedJudgeDemo validates code, expiry and portal quota"]
    Code --> Choice{"Selected portal"}
    Code -->|Invalid or capped| Reject["Deny or throttle"]
    Choice -->|Operations| Ops["Hashed OPS_VIEW grant on shared demo tenant"]
    Choice -->|Customer Chat| Setup["Provision independent synthetic tenant and case"]
    Setup --> Customer["Hashed 30-minute CUSTOMER token"]
    Ops --> DeskGate["Operations role and tenant checks"]
    Customer --> ChatGate["Purpose, tenant, case, expiry and revocation checks"]
    DeskGate --> Read["Read-only queue and details"]
    ChatGate --> Turn["Scoped chat and policy workflow"]
```

## Action state transitions

```mermaid
stateDiagram-v2
    [*] --> PENDING: Current consent and durable intent
    PENDING --> REJECTED: Preflight fails before launch
    PENDING --> CANCELLED: Consent or ownership changed
    PENDING --> SENDING: Reserve quota and shipment effect
    SENDING --> HELD: Possible send requires reconciliation
    HELD --> VERIFIED: One attributable effect proved
    HELD --> INCIDENT: Conflicting evidence
    HELD --> HELD: Evidence incomplete
```

This diagram covers the shipment action lifecycle. Conversation ownership and contact suppression are independent state. STOP is persisted at contact scope and may cancel an unsent action. An already possible send still needs read-back. A separate opt-out obligation records remote synchronization.

## Deployment and scaling

Render Free runs one Spring Boot image with its bundled Vite build. Neon PostgreSQL stores durable authority using encrypted transport and separate migration/runtime roles. Intake is paginated and the desk bounds page size. JDBC pools, request limits and durable per-key pacing bound resource use. The current path uses the local loopback adapter or hosted SQL simulator. The fixed-origin official read probe is separate. A complete official write adapter and signed-in evaluator activation still require confirmed contracts and approvals. Free-service wake latency can exceed an unconfirmed judge timeout.

## Engineering trade-offs

| Decision | Why | Cost / limitation |
| --- | --- | --- |
| Modular monolith, packaged UI | Small deployment surface, same-origin requests, simple local reproduction | Coarser scaling and failure isolation than independently deployed services |
| PostgreSQL transactions and explicit fencing | Durable authority and revision-specific consent; concurrency and crash safety | Requires a healthy DB; locks and reconciliation add operational complexity |
| Bounded local conversation, no external runtime inference | Predictable scope, customer privacy and bounded inference cost | Less open-domain flexibility; clarification can be necessary |
| Attributed independent read-back, not blind retry | Prevents duplicate or misleading success after a lost acknowledgement | Unknown outcomes remain held for reconciliation rather than instantly marked done |
| Scoped short-lived grants instead of public writes | Supports judge self-service while limiting role and tenant authority | Code distribution must remain private and issuance has capacity/expiry controls |
| Synthetic-first demonstration with explicit capability flags | Reproducible evidence without unauthorized live courier writes | Production delivery, payment, RTO savings and official evaluator compliance remain unverified |

## External contract paths and tool mappings

The saved requirements matrix lists the paths below. They are retained in the code without renaming. `HttpTms` maps the HTTP adapter and `TmsPort` is the internal Java interface; these are not a claim of active hosted official tools.

| Contract method and path | Code mapping |
| --- | --- |
| GET `/v1/ndr` | `TmsPort.page` / `HttpTms.page` |
| GET `/v1/shipments/{awb}` | `TmsPort.shipment` |
| GET `/v1/pincodes/{pincode}` | `TmsPort.serviceability` |
| POST `/v1/shipments/{awb}/reattempt` | `ActionChoice.Kind.REATTEMPT` |
| POST `/v1/shipments/{awb}/address` | `ActionChoice.Kind.ADDRESS` |
| POST `/v1/shipments/{awb}/payment-mode` | `ActionChoice.Kind.PREPAID` |
| POST `/v1/shipments/{awb}/rto` | `ActionChoice.Kind.RTO` |
| POST `/v1/shipments/{awb}/opt-out` | `ActionChoice.Kind.OPT_OUT` |
| POST `/api/eval/conversations` | `EvaluatorController.start`; request `awb`, `tms_api_key`; response `conversation_id`, `messages[].text` |
| POST `/api/eval/conversations/{id}/messages` | `EvaluatorController.turn`; request `text`; response `messages[].text` |

Sources: [TmsPort](src/main/java/com/dellivery/reschedule/TmsPort.java), [HttpTms](src/main/java/com/dellivery/reschedule/HttpTms.java), [ActionChoice](src/main/java/com/dellivery/reschedule/ActionChoice.java), and [EvaluatorController](src/main/java/com/dellivery/reschedule/EvaluatorController.java). Literal request/response field names are preserved. The official contract has been checked against the saved requirements matrix and local evidence; organizer-specific tool-name requirements and live evaluator behavior remain unconfirmed unless separately authorized and tested.
