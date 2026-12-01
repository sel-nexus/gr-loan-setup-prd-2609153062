# GR Loan Setup

Synthetic Group Retirement Service Center operations demo. Angular 14 + Spring Boot 3.0.13 / Java 21. **No database or real payments. Run exactly one backend instance.** Reset, restart and task replacement destroy session-created work and restore the packaged book.

## Demonstration login
Select a row on `/login`, then click **Sign in**, or type credentials. Every password is `demo` (demonstration only).

| User | Name | Roles |
|---|---|---|
| ana.analyst | Ana Analyst | PORTAL_VIEW, LOAN_SETUP |
| tom.lead | Tom Lead | PORTAL_VIEW, LOAN_SETUP |
| sam.support | Sam Support | PORTAL_VIEW, LOAN_SUPPORT |
| vic.viewer | Vic Viewer | PORTAL_VIEW |

Viewer/support cannot submit. Support alone can replay a failed disbursement through the API. There is no replay/control UI, participant registration or live integration.

## Run locally
Install Java 21, Maven >=3.6 and Node 16.20.2 for Angular. Playwright 1.64.1 requires a modern Node runtime (verified with Node 24); use it only for E2E tooling.

Backend: `mvn -f backend/pom.xml spring-boot:run`.
Frontend, from `frontend/`: `npm ci --no-bin-links --ignore-scripts`, then `node node_modules/@angular/cli/bin/ng.js serve --host 0.0.0.0 --proxy-config proxy.conf.cjs`.
Open `http://localhost:4200`. The development proxy forwards same-origin `/api` to the configured backend. Set `API_PROXY_TARGET` to override its target. Backend reads environment-bound `application.yml`; it does not load dotenv. Each tier's `.env.example` documents its configuration contract. Do not commit real secrets.

## Containers
`docker compose up --build -d` builds separate frontend/backend services, with nginx proxying to `backend:8080`. Default ports are 4200/8080; override `FRONTEND_PORT`/`BACKEND_PORT`. Exactly one backend replica is configured. Health: `/api/health`; UI root and extensionless deep links return the app.

Combined demo: `docker build -f Dockerfile.combined-demo -t gr-loan-demo .`, then `docker run --rm -p 8080:8080 gr-loan-demo`. This image embeds Angular assets into the Spring JAR. All containers use UTC; decisions use injected America/New_York time. AWS ALB/CloudFront/ECS deployment is a separate downstream step; do not enable backend autoscaling.

## Verification
- Backend unit/API/coverage: `mvn -f backend/pom.xml verify` (JaCoCo service/stub line coverage >=80%).
- Angular components, from frontend: `node node_modules/@angular/cli/bin/ng.js test --watch=false --browsers=ChromeHeadless`. Set `CHROME_BIN` to installed Chromium; sandbox also requires `TMPDIR=/tmp` for its Unix socket path limit.
- Angular production: `node node_modules/@angular/cli/bin/ng.js build --configuration production`.
- Live cross-feature chain: `python3 integration_test.py` with backend running; optional `INTEGRATION_BASE_URL`.
- E2E, from frontend under modern Node: `node node_modules/@playwright/test/cli.js test`. Config uses full `channel: chromium`; install matching browser with the local CLI if absent. `E2E_BASE_URL` and `E2E_EXTERNAL_SERVER=true` target an existing preview. Otherwise launcher starts Maven and Angular; set `ANGULAR_NODE` to Node16 executable (sandbox default `$HOME/sdk/node16/bin/node`).
- Visual evidence: `node e2e/visual-preflight.cjs` from frontend with live server; captures screenshots, accessibility representation, styles and HTML under `verification/`.

## API and rules
All API calls are same-origin session-based JSON. Bootstrap readable CSRF cookie with public safe `GET /api/auth/csrf`; mutations send `X-XSRF-TOKEN`. Login rotates session/CSRF; obtain a fresh token afterward. Every response carries `X-Correlation-Id`; controlled errors omit secrets/host/stack information. JSON request body limit defaults to 65536 bytes (`MAX_REQUEST_BYTES`), returning controlled 413 when exceeded.

Endpoints: auth login/logout/me; business-date; contracts `q` filtering number/owner/plan; contract inquiry/loan-context; `/api/activity`; loan submit/status/audit; failed-only disbursement replay; demo-profile clock/stub-mode/reset/disbursements. Demo controls are absent when demo profile is off. Disbursement lists return `{items,correlationId}`; audit returns chronological event rows.

POST `/api/loans` uses UUID clientRequestId, ISO tradeDate, type 0/2, loanAmount/loanAmountConfirm for Type 0 only, interestRate/interestOverrideReason, boolean payrollDeduction/autoTransfer, loanUse/years, confirmationHandling, otherDeduction `{apply,amount}`, PRINT/HOLD and applicable approvalReceived flags. Server derives hidden defaults and setup MMDDYYYY/Y-N/E-S/M-Q/P-H mappings. Created and held return 202; validation 400, duplicate 409, rejection 422, timeout 504. Same UUID returns its original outcome. Three bounded trigger attempts reuse `{loanId}-DISB`; held requests are never released by this Portal.

## Seed and limitations
35 contracts: eleven supplied canonical records (GR1000003 intentionally absent) and 24 approved deterministic population records; seven plans, three agents and supplied NYSE holidays. History is a fixed 2026 baseline with 32 triggered, six held, four failed, four rejected, two stale-created; none belongs to GR1000001. Current date is real time unless demo override is set, so daily metrics are not forced to seed values.

Human-approved canonical exceptions: maximum available zero when outstanding-count limit reached; Reese displays default reason; the 457(b) contract has no invented loan plan/quote. Missing synthetic addresses/population/history were generated deterministically; Reese's unspecified default balance is $8,000. Supplied addresses and Jordan's masked SSN `***-**-4821` are preserved.

Desktop minimum 1280px, specified GR/Material style, no hamburger/mobile redesign. Narrow viewport evidence records this intentional boundary. This demo is not a production financial platform or accessibility certification. The required old framework pins have known dependency-audit findings and should be reviewed before any production use; do not silently upgrade the specified baseline.
