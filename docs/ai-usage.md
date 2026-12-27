# AI usage log and human ownership

The [submission disclosure](../AI_USAGE.md) records current verification scope and the limits of historical attribution. This page is an earlier activity summary.

## Disclosure

Project records report ChatGPT/Codex and Gemini/Antigravity assistance with implementation, tests and debugging. Codex support for documentation, test execution, release verification and evidence is recorded in the project. The exact historical division of work by tool remains owner-reported.

Parth Dhote owned the problem interpretation, product direction, business outcomes, architectural and safety decisions, approval boundaries, manual customer experience feedback, and release/submission decisions. The human walkthrough and personal understanding remain the participant's responsibility. AI-generated implementation and reports were reviewed iteratively against stated requirements and test evidence; the tools did not establish organizer authorization or real-world outcomes.

| Activity | Human contribution | AI contribution |
| --- | --- | --- |
| Requirements and discovery | Interpreted the challenge; prioritized RTO, resolution speed, cost, trust and safety | Assisted structuring requirements, traceability and research drafts |
| Architecture and engineering | Selected requirements, technology direction, constraints and approval gates | Generated and edited Spring Boot, PostgreSQL/Flyway, React and TypeScript implementation; proposed alternatives |
| Conversation design | Manually tested the chat, reported language drift, repetitive replies and irrelevant responses; defined bounded friendly interactions | Implemented routing, policy, language fixes and regression cases |
| Quality and security | Set verification requirements and reviewed results; authorized changes and scope | Generated tests, executed automated checks and helped investigate failures and secret exposure risks |
| UX and release | Set product styling and judge access requirements; controlled release and submission decisions | Assisted frontend implementation, deployment and browser verification within the approved scope |
| Documentation and walkthrough | Owns final review and explanation of the project | Assisted writing README, diagrams, reports and walkthrough material |

## Runtime AI versus development tools

The current hosted participant chat uses local bounded interpretation, deterministic policies and authoritative records. External Gemini inference is disabled. An earlier separately scoped synthetic model rehearsal was evaluated; it is not a production customer-data path. The official TMS and official evaluator remain inactive on this hosted demo. AI assistance does not imply the runtime has active open-domain generative responses.

## Verification and limits

See [verification](verification.md), [acceptance status](acceptance-55.csv) and [architecture](../ARCHITECTURE.md) for test scope, exact release revisions and limitations. No raw customer data, private input labels, keys, conversation credentials or private AI transcripts are published. No production RTO improvement is asserted.
