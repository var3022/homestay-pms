# Full PMS combined regression checkpoint — 10 December 2026

## Verified PASS (isolated development branch only)

- GitHub Actions run **48558512607** completed successfully at commit **43db4fa71a8b6dedc971458be4799e4de64185df**.
- **Full backend:** 1,325 tests run, **0 failures, 0 errors, 1 skipped**.
- **Database:** PostgreSQL 16 disposable service; authentic Flyway V1–V42 history applied, followed by restricted runtime role grants.
- **Targeted:** finance reconciliation (15 tests); booking and inventory (30 tests); owner capital, operating expenses, supplier payments, fixed assets, depreciation, role privileges, staff authentication, room reassignment, collections, and synthetic end-to-end guest lifecycle passed.
- **Frontend:** TypeScript, lint, automated frontend tests and production build passed.
- No persistent database, production deployment, OTA connection, payment processor, or real customer data were touched.

## Resolved from failed preliminary full runs

1. Restored reliable isolated DB testing: separate pre-V10 migration DB, explicit test-only credentials, Flyway schema history, bounded pools and Spring context cache.
2. Corrected test cleanup to disable only USER triggers, never system or FK enforcement.
3. Corrected legacy staff-auth tests to reflect current explicitly approved behavior: append-only audit INSERT permitted; mutations denied; failed-login recording permitted while direct assertion of login success is rejected.
4. Fixed operational finance audit **permission failure** without broadening pms_app permissions. Additive migrations **V38–V42** install narrowly scoped SECURITY DEFINER audit triggers for owner registration/capital, vendor registration/expenses, supplier payments, asset policy/acquisition/operational changes, depreciation policy/postings. The affected application services no longer issue unauthorized audit INSERTs. The asset operational update uses a transaction-local audit actor. Each domain has passing PostgreSQL tests under restricted privileges.

## Still blocked for real-data release

- The integrated source currently exists **only in ephemeral CI**; finance and booking PR branches have not been permanently merged or release reviewed. A clean, reviewed release branch and production migration plan are required.
- Need real browser-to-backend-to-posting acceptance, including staff role checks and corrections/retries, for reservations, collections, owner contributions, expenses, assets and refunds.
- The frontend finance workspace is primarily reporting. Manual owner capital, expense and asset posting forms are not yet verified.
- Refund and reversal/settlement workflow has not been built and accepted.
- Some reconciliation/import service code paths still have direct finance audit INSERT expressions; targeted/full suites passing does **not** prove all unexercised operations are production-safe. Review and test those paths before go-live.
- Production profile activation, least-privilege credentials, access boundary, rate limiting, monitoring, encrypted scheduled backup and full isolated restore remain deployment-specific gates.
- OTA stock synchronization is absent. Public instant booking, public availability and payments stay OFF.

**Decision: integration regression gate PASS; production launch gate BLOCKED.** Do not merge/deploy or enable customer-facing live inventory based on CI alone.
