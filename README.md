# Dellivery

Dellivery is a controlled non-delivery report workflow with Java 21, Spring Boot, PostgreSQL, Flyway, and a packaged React exception desk. Synthetic fixtures exercise courier instructions and independent effect evidence. Live mutation and model egress are disabled.

## Start here — competition reviewers

- [Live synthetic demo](https://dellivery-ndr-resolution.onrender.com/ui/index.html)
- [Judge access and walkthrough instructions](docs/judge-guide.md) (competition code supplied privately)
- [Latest verification and release limitations](docs/verification.md)
- [Public 55-criterion acceptance status](docs/acceptance-55.csv)
- [Business impact assessment](docs/business-impact.md)

Failed cash-on-delivery attempts become NDR cases. Late decisions can waste a courier visit or turn a recoverable shipment into a return. Dellivery captures the customer’s current choice, enforces consent and STOP, and reports an instruction after independent effect verification. Operations can inspect unresolved work and masked case history.

Open the live demo, choose **Operations** or **Customer Chat**, enter the competition code supplied privately with the submission, and select **Connect**. Operations gives a read-only queue and case details. Customer Chat opens a fresh synthetic case for 30 minutes. Try a future date within three days, excluding Sunday, then confirm the latest recap.

The prior full frozen evaluation measured **300/300 policy matches** on a clean retry, including 15 quiet STOP outcomes that differ from the sample acknowledgement. The hosted service demonstrates simulated instruction effects. The targets are RTO below 24%, reattempt success above 70%, median resolution below two hours and ₹10 per incremental rescue. These targets require real cohort and cost data.

## Test access, configuration and AI usage

- **Hosted judge login:** choose Operations or Customer Chat and use the same private competition access code supplied in the authorized submission. No account creation is required. Operations is read-only; Customer Chat creates a separate synthetic case and a 30-minute scoped session. Do not use production or staff credentials. [Judge guide](docs/judge-guide.md).
- **Local test login:** generate the operator grant in your own PowerShell session using the local-demo instructions below. Synthetic fixtures are supplied by the runner. No real customer or courier key is required.
- **Environment template:** [`.env.example`](.env.example) lists configuration names and safe defaults; credential values are deliberately blank. Generate local secrets and export the variables into PowerShell as described below. Spring Boot does not automatically load a dotenv file. Never commit a populated `.env` or `.env.*` file.
- **Architecture:** [system diagram, logical ER model, trade-offs and endpoint contract](ARCHITECTURE.md).
- **AI disclosure and usage log:** [AI_USAGE.md](AI_USAGE.md).

## AI usage disclosure

Parth Dhote led the project and defined its requirements, architecture direction, engineering trade-offs, safety constraints and acceptance criteria. AI coding tools generated and edited implementation and tests, and assisted with debugging, review, documentation and release verification under his direction. Parth owns the submission and is responsible for understanding and defending the solution. Hosted customer chat uses deterministic policy with external inference disabled.

## Repository structure

| Path | Contents |
| --- | --- |
| `src/main/java/com/dellivery` | Spring Boot service, scoped workflows, policy, persistence and adapters |
| `src/main/resources/db/migration` | Flyway V1–V9 schema |
| `src/test/java` | Unit, PostgreSQL, contract and private-input evaluation harnesses |
| `frontend/src`, `frontend/tools` | React desk and chat, local fixture runner and browser checks |
| `docs` | Discovery, acceptance matrix, hosting and verification evidence |

## Windows PowerShell setup

Installations needed are JDK 21, Node 24 (verified 24.13.0 with npm 11.6.2), and Docker Desktop with Linux containers. Optional browser evidence uses installed Microsoft Edge. Start Docker Desktop if needed. First build uses Maven Central, npm and Docker Hub. Subsequent offline builds require populated caches.

From the project root, set `JAVA_HOME` to your installed JDK 21 directory. With JDK 21 first on PATH, these commands select it and verify the wrapper runtime.

```powershell
$javaOnPath = (Get-Command java.exe -CommandType Application | Select-Object -First 1).Source
$env:JAVA_HOME = Split-Path -Parent (Split-Path -Parent $javaOnPath)
& (Join-Path $env:JAVA_HOME 'bin/javac.exe') -version
.\mvnw.cmd --version
docker version --format '{{.Server.Version}}'
npm.cmd --prefix frontend ci --ignore-scripts --no-audit --no-fund
npm.cmd --prefix frontend run lint
npm.cmd --prefix frontend run build
.\mvnw.cmd -B -ntp clean package
```

Maven enforces Java 21 during the build. The script-only wrapper pins Maven 3.9.9 and checks the distribution checksum.

### Start an owned local database and run the app

Select a free port and a new Compose project name for your first run. Check for listeners and make sure the project name has no existing containers or volumes before creating resources. Keep the original configuration for repeat starts against the same volume.

```powershell
$composeProject = 'dellivery-local'
$env:DELLIVERY_DB_NAME = 'dellivery_local'
$env:DELLIVERY_DB_PORT = '15432'
$env:DELLIVERY_DB_PASSWORD = [Convert]::ToHexString(
    [Security.Cryptography.RandomNumberGenerator]::GetBytes(24)
)
Get-NetTCPConnection -LocalPort $env:DELLIVERY_DB_PORT -State Listen -ErrorAction SilentlyContinue
docker ps -a --filter "label=com.docker.compose.project=$composeProject"
docker volume ls --filter "label=com.docker.compose.project=$composeProject"
docker compose -p $composeProject up -d --wait postgres
& (Join-Path $env:JAVA_HOME 'bin/java.exe') -jar target/dellivery-0.1.0-SNAPSHOT.jar
```

The `local` default profile reads the three `DELLIVERY_DB_*` values. A DB name must start with `dellivery_` and use lowercase ASCII letters, digits and underscores. The PostgreSQL driver uses the fixed localhost host and the synthetic Compose role. The application uses the same synthetic value supplied to the container. Keep it in the shell for disposable runs. If retained for development, store it in a private environment file outside version control and reapply the same value on restart. PGDATA initialization uses the first value for that volume. `SERVER_PORT` can select another local HTTP port. The default is 8080.

In a second terminal:

```powershell
curl.exe -i http://127.0.0.1:8080/actuator/health/liveness
curl.exe -i http://127.0.0.1:8080/actuator/health/readiness
curl.exe -i http://127.0.0.1:8080/actuator/env
```

Liveness and readiness respond with HTTP 200 and `{"status":"UP"}` on a healthy start. With the DB down after startup, readiness responds with HTTP 503 and `{"status":"DOWN"}`, and liveness stays up. An unavailable DB at boot prevents Flyway from completing startup. Other paths return HTTP 403. Both the HTTP server and published PostgreSQL port default to loopback. The only public handlers on this local listener are the two GET probes.

### Run real PostgreSQL tests

`mvnw.cmd test` runs unit tests without a database. Run the integration test against a fresh, disposable PostgreSQL 17 volume. Use a different Compose project and port from your development DB. The test requires `dellivery_it` and refuses a database where the application tables already exist.

```powershell
$testProject = 'dellivery-it-local'
$env:DELLIVERY_DB_NAME = 'dellivery_it'
$env:DELLIVERY_DB_PORT = '15433'
$env:DELLIVERY_DB_PASSWORD = [Convert]::ToHexString(
    [Security.Cryptography.RandomNumberGenerator]::GetBytes(24)
)
Get-NetTCPConnection -LocalPort $env:DELLIVERY_DB_PORT -State Listen -ErrorAction SilentlyContinue
docker ps -a --filter "label=com.docker.compose.project=$testProject"
docker volume ls --filter "label=com.docker.compose.project=$testProject"
docker compose -p $testProject up -d --wait postgres
docker compose -p $testProject exec -T postgres createdb -U dellivery dellivery_slice_it
.\mvnw.cmd -B -ntp -Ppostgres-it clean verify
```

Read the unit and integration XML summaries in `target/surefire-reports/` and `target/failsafe-reports/`. The foundation regression runs against `dellivery_it`. The controlled slice uses `dellivery_slice_it`, generates synthetic grants in memory and starts an independent loopback HTTP TMS double. The 40-page intake and replay use real PostgreSQL pacing and take several minutes. A full rerun needs a fresh owned test volume.

### Stop and diagnose

- Stop the app you launched with Ctrl+C. Use `docker compose -p $composeProject stop postgres` to stop the owned dev database while retaining its data.
- Once the disposable test run is finished and you have verified the test project name and its resources, use `docker compose -p $testProject down --volumes` to remove only its container, network and test data. Clear the three temporary environment variables when finished.
- For a port conflict, choose another free port. For a missing Docker engine, start Docker Desktop and verify the server version. For a boot failure, check the project DB health with `docker compose -p $composeProject ps` and review local startup diagnostics. Confirm settings first if the volume already exists.
- On Flyway validation failure, compare the applied migration history to the packaged migration and correct with forward-only migrations. Preserve the applied migration and the data during diagnosis.

## Boundaries

`DelliveryApplication` starts a single process. The database package supplies the Spring-owned pool and checks the baseline over JDBC. Flyway validates migrations before startup succeeds. V1 establishes the tenant namespace. V2 extends it with contact, shipment, case, scan, choice, action, timeline and quota records. The default web configuration allows only the two health probes.

## Controlled scheduling

The integration suite exercises protected HTTP journeys, independent wire counts, PostgreSQL race and process-crash scenarios. It requires no sandbox credentials. The React bundle is built in `frontend/dist/ui` and copied into the JAR as static assets. The default startup remains health-only.

| Setting | Purpose |
|---|---|
| `DELLIVERY_CONTROLLED_ENABLED=true` | Opt in to the protected local routes |
| `DELLIVERY_CONTROLLED_TENANT` | Opaque synthetic tenant UUID |
| `DELLIVERY_CONTROLLED_ORIGIN` | HTTP origin on `127.0.0.1` and a specific port |
| `DELLIVERY_CONTROLLED_TMS_KEY` | Credential for the local double |
| `DELLIVERY_CONTROLLED_COMMAND_GRANT` | Separate `X-Dellivery-Grant` header credential |
| `DELLIVERY_CONTROLLED_ADDRESS_KEY` | 32 random bytes encoded as Base64, kept in secure local config to protect address revisions and intent bodies |
| `DELLIVERY_CONTROLLED_EVALUATOR_ENABLED=true` | Explicit loopback-only controlled evaluator mode; defaults off |
| `DELLIVERY_CONTROLLED_WORKER_ENABLED=true` | Bounded local synthetic opening, reminder, handoff and opt-out worker; defaults off |
| `DELLIVERY_CONTROLLED_REMINDER_MINUTES`, `...HANDOFF_MINUTES` | Silence-policy hypotheses, default 30 and 60 minutes |

- Start or resume intake with `POST /local/scans`. Call `POST /local/scans/{id}/next` for each page until `COMPLETE` or `DRIFT`. A failed read leaves the cursor unchanged. Start a new scan to recover from drift.
- List opaque cases with `GET /local/cases`. The optional `after` query parameter takes the last UUID of a page. Read the status and masked timeline at `GET /local/cases/{id}`.
- Send a new UUID `commandId` and `text` to `POST /local/cases/{id}/turns`. Submit a valid future date and `morning`, then `evening`. Confirm the exact displayed recap including revision, date and slot. After a correction, a bare yes triggers clarification. A scoped customer or evaluator can use an immediate natural affirmative for the first exact recap, subject to current authority and reference validity.
- Use `POST /local/cases/{id}/reconcile` for an uncertain action. A verified effect requires one attributable history delta. `HELD` and `INCIDENT` remain visible. `POST /local/cases/{id}/claim` fences unsent automation. Clear STOP suppresses the related contact scope and yields an empty response.

All controlled writes go only to the independent loopback double. The local opt-out synchronization is a separate obligation. Clear STOP persists local suppression regardless of that result. Provider opt-out synchronization and live evaluator activation remain release gates.

### Run the real React synthetic desk

Use the dedicated local database above. Stop any prior JAR process before starting the demo. The node runner launches a seven-record loopback TMS and the packaged app, using in-memory generated TMS and address credentials and a new isolated local tenant. The operator grant is supplied privately in your shell.

```powershell
$env:DELLIVERY_CONTROLLED_COMMAND_GRANT = [guid]::NewGuid().ToString()
node frontend/tools/local-demo.mjs
```

Open `http://127.0.0.1:8080/ui/index.html`, use the operator grant from your own shell, and click **Sync NDR feed**. Select a case to inspect its masked history, claim it, or start a scoped synthetic customer session. Tamil, Hindi, Hinglish and English are supported through the local language selection and constrained commands. Choose a valid future date and window, correct it, then confirm the exact current recap. Address corrections use the protected form of `address <house/line> | <landmark> | <city> | <six-digit PIN>`. The local double accepts the documented synthetic PIN 111111. Actual serviceability always uses the configured TMS adapter and never a hard-coded decision in the app. Prepaid and return require explicit current-revision consent. No real address/customer values are needed.

The controlled operator API exposes `GET /local/desk` for scoped queue and measures, `GET /local/brands` and versioned narrowing with `POST /local/brands/{brand}`, `POST /local/cases/{id}/customer-session` for a distinct expiring participant token, and `POST /local/cases/{id}/question` for a reviewed owner-bound synthetic question. `POST /local/cases/{id}/sync-opt-out` progresses only the protected obligation and never grants elective authority. The two evaluator POST routes accept their literal documented JSON when the explicit local test flag is active. HTTP errors and empty quiet envelope remain provisional until signed-in verification.

To reproduce the installed-browser checks against the packaged JAR, create the dedicated browser database in the owned test Compose instance. Set an existing private output directory outside the application tree, then run:

```powershell
docker compose -p $testProject exec -T postgres createdb -U dellivery dellivery_ui_it
$env:DELLIVERY_UI_EVIDENCE_DIR = '<existing private evidence directory>'
node frontend/tools/ui-evidence.mjs
```

The runner uses actual backend APIs, independent HTTP history and a scoped browser session, captures desktop/mobile PNGs, then stops its own app and test double. Keep the private captures separate from the project. For frontend-only development use `npm.cmd --prefix frontend run dev` with the controlled backend on the documented localhost port; Vite proxies only the local API.

### Recovery, schema and hosted profile

Flyway V3 adds protected choice kinds, separate opt-out obligations, brand policy versions, participant grants, synthetic silence state, and budget recovery evidence. V4 permits a separately confirmed reattempt after a verified address or payment-mode change. It keeps the shipment active-effect guard and distinct verified-kind identity. V5 adds encrypted address context/drafts and participant-scope binding. V6 adds tenant-scoped operator membership and expiring, revocable read credentials. V7 adds a dedicated synthetic demo authority. Preserve all applied versioned migrations.

The database budget paces actual starts, records a durable cooldown and distinguishes feed and interactive waiters. A local OS lock in `.runtime/locks` serializes a configured key's process lifetime. Stop the old sender and confirm its process exited before starting another instance in the **same working directory**. Do not remove or relocate the lock directory while any sender may run. The new instance acquires the exclusive lock before auditing and retiring an abandoned marker from the same scope, waits a conservative full minute, and keeps the affected shipment held for read-only reconciliation. Older markers lacking compatible ownership remain blocked. No application route clears a marker or resends a possibly transmitted effect.

The default and controlled profiles keep PostgreSQL and HTTP on loopback. The hosted profile validates PostgreSQL TLS and uses separate migration and runtime roles. Hosted synthetic mode serves the judge flows described above, while the default hosted configuration exposes health only. Official TMS writes, runtime inference and the public evaluator remain disabled. Build the non-root image locally using `docker build -t dellivery-local:audit .`. Its build context excludes private evidence and credentials.

Provider candidate integration is default-off and separate from authority. The test-only frozen `SyntheticReaderBenchmark` accepts a typed projector and strict candidate response; its explicit live main requires independently verified zero-spend eligibility and the model/key configuration. No model, raw address field or private gold is sent during ordinary builds/tests. The explicit `SandboxReadProbe` test uses an already approved isolated credential and a dedicated `dellivery_live_read_it` database solely for bounded read-only contract checks. Neither experiment runs through the default Maven profiles.

## Release status and documentation

The application is designed for NDR resolution with verified instruction effects and explicit exceptions. The [hosted demo](https://dellivery-ndr-resolution.onrender.com/ui/index.html) uses a dedicated PostgreSQL simulator ledger and the deterministic application workflow. Operators and customers use distinct expiring grants issued through the authorized desk. Participant chat stays local. Official TMS writes and the official evaluator are disabled on this service. Simulator effects do not establish physical deliveries, payments, or avoided returns.

For competition reviewers, follow the [judge walkthrough](docs/judge-guide.md). Use the same private competition code on either portal; judge customer sessions are isolated from the shared read-only Operations queue. The separately authorized staff workflow can sync the NDR feed, select cases and issue customer participant grants. Today remains unavailable until the courier’s IST cutoff is verified. Use a permitted future window within three days, skipping Sunday.

- [Client discovery and outcome definitions](docs/discovery.md)
- [Two-page A4 client discovery](docs/discovery.pdf)
- [Public-safe verification record](docs/verification.md)
- [Final submission readiness](SUBMISSION_READINESS.md)
- [Architecture and recovery](docs/architecture.md)
- [Hosting and configuration plan](docs/hosting.md)
