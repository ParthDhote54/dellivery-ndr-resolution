# Architecture and recovery

The Java 21 Spring Boot application packages a React/TypeScript UI with a PostgreSQL authority. JDBC, Flyway and explicit transaction templates own persistence. Controllers authenticate and delegate. `ConversationPolicy`, `NaturalConversation`, `SchedulingPolicy`, `Language` and `ActionChoice` interpret bounded input; `Reschedule` owns consent, revision and dispatch. `Intake` stages feed observations; `CaseStore` and `Desk` read scoped case state; `BrandPolicies` narrows permitted behavior. `ParticipantSessions` binds customer identity to a case and the current recap. `EvaluatorController` uses the shared service. `TmsPort` separates official HTTP adaptation from controlled test authorities.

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
    T -.-> A["HttpTms adapter (official activation gated)"]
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
    CONTACT_GUARD ||--o{ SHIPMENT : protects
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
    DEMO_TENANT ||--o{ DEMO_SHIPMENT : owns
    DEMO_SHIPMENT ||--o{ DEMO_EFFECT : records
    TENANT ||--o{ TMS_BUDGET : owns
    TMS_BUDGET ||--o{ TMS_START : records
    TMS_BUDGET ||--o{ BUDGET_RECOVERY : audits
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
