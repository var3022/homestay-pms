# V38 — Operational launch gap audit (10 December 2026)

Status: **READ-ONLY CODE AUDIT; NO PRODUCTION ACCEPTANCE**.

Scope: Original full PMS `feature/public-live-booking` (which inherits the website changes), and the isolated finance+booking V38 CI test combination. Operational V1 (la-vivante-ops) evidence is from a separate Codex checkpoint; **do not merge code or database histories**.

## Verified engineering evidence

- V38 disposable GitHub Actions run 48536014702 successfully compiled the temporarily merged finance+booking+website source, applied V1–V37 SQL, and ran **15 finance + 30 booking PostgreSQL integration tests** successfully. Frontend lint, typecheck, tests and production build passed.
- Later isolated run 48543912572 passed the same checks plus five unit regression tests for the prod-profile authentication guard.
- No live database, external OTA account, real customer, or production browser acceptance was part of either CI run.

## Workflow-by-workflow assessment

| Workflow | Full-PMS code evidence | What remains before real-data acceptance |
| --- | --- | --- |
| Staff reservation creation | `frontend/src/app/dashboard/reservations/page.tsx` posts to `/api/guests` and `/api/reservations`; backend `ReservationController` supports create and idempotency. | Prove a real **synthetic** browser session can fetch active room types and booking sources, create a reservation and display it. Verify correct property scoping and permissions. |
| Room allocation and check-in/out | Same reservations page posts room assignments and check-in/out; concurrency tests pass on isolated PostgreSQL. | Browser-level room assignment, non-availability, cancellation and checkout scenarios on an isolated staging instance. |
| Advance and outstanding collections | `ReservationBillingPanel.tsx` posts folio, advance receipts, earned charges, deposit applications, and AR collections with idempotency keys. | Complete browser-to-backend-to-journal receipts/balances proof, including payment retries, permissions and recovery. |
| Owner capital, operating expenses, fixed assets | `frontend/src/app/dashboard/finance/page.tsx` shows these amounts as ledger reporting metrics. The inspected finance navigation offers reporting, journal entries, cashbook and bankbook, **not verified manual posting forms**. | Locate or implement audited, authorized manual-entry UI + service for current/historical entries. Test the actual postings and reconcile books. Operational V1 has synthetic browser evidence for these flows, but the code must not be copied blindly. |
| Refunds | Reservation UI explicitly warns cancellation does not refund or reverse posted folio payments. No refund workflow was verified in this audit. | Design and test an authorized, idempotent refund lifecycle with financial journal treatment and cash/bank settlement evidence. |
| Backup/recovery | Earlier synthetic encrypted backup/restore evidence exists, outside V38 CI. | Target-deployment backup schedule, historical snapshot checks, complete reservation+collection+finance restore, user-session revocation and recoverability drill. |
| OTA synchronization | Booking release documentation requires reliable Airbnb/Agoda updates before advertising shared live availability. | Select sanctioned connectivity path and verify import, freshness, conflicts and operational alerts; keep public instant booking off in the meantime. |

## Cross-project decision

Codex's latest `la-vivante-ops` checkpoint reported 51 targeted finance tests, 121 reservation/collection tests, 324 frontend tests, but **26 failures and 31 errors across its 1,292-test backend run**, a blocked browser reservation form and incomplete refunds. It is preserved, not approved.

**Full PMS is the primary release candidate, not a launch-approved system.** Do not merge the two repositories or their migrations.

## Next gate: synthetic browser acceptance

1. Provision isolated app/DB with strict production-like authentication, synthetic data only.
2. Seed one property, active room types, physical rooms, booking sources, approved test roles and bank/cash accounts through documented/admin paths.
3. In browser, create guest -> reservation -> assign room -> collect advance -> check in -> recognize earned charge -> collect balance -> check out.
4. Verify each resulting journal, receipt, audit event and inventory effect, including duplicate/retry and permission-denied paths.
5. Document missing finance entry/refund flows. Do not mark as passed based on UI presence or compilation.
6. Keep deployment, production migrations and public payment/availability switches disabled until separate acceptance gates.

Do not deploy or merge a production branch based solely on this audit.

## Updated isolated regression evidence — 10 December 2026

CI run [48558512607](https://github.com/var3022/homestay-pms/actions/runs/48558512607) on commit `43db4fa71a8b6dedc971458be4799e4de64185df` passed **all 1,325 backend tests with zero failures, zero errors and one skipped test**. The combined PostgreSQL finance/booking tests, V1–V42 Flyway migrations, synthetic Spring/MockMvc guest-lifecycle acceptance, finance contribution/expense/asset tests, staff authorization and frontend validation also passed. V38–V42 repair the discovered direct-finance-audit permission mismatch by using restricted database-generated audit triggers. This evidence is **not** proof of actual browser financial posting, production hosting, OTA synchronization, or refund readiness; all corresponding launch blocks above remain in force.
