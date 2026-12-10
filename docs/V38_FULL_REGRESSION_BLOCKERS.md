# V38 full backend regression: release blockers

Date: 2026-12-10. Environment: GitHub Actions isolated CI only; disposable PostgreSQL 16 at 127.0.0.1:5433; **no production access or deployment**.

## Confirmed outcomes

- The combined finance+booking+website source compiles successfully.
- Flyway V1–V37 migration against a disposable database succeeded; restricted database grants applied.
- Targeted PostgreSQL suites: 15 finance and 30 booking tests passed.
- The additional five combined runtime-role privilege tests passed (run #48553738810, targeted step).
- Frontend tests, lint, type checking and production build passed.
- Full backend run #48552009875: **1,320 tests, 3 assertion failures, 73 errors, 1 skipped**. It is **NOT a passing release gate**. The full suite may include legacy tests with incompatible expectations, but substantive runtime authorization failures must not be excused as test-only.

## Root-cause evidence

1. **Finance audit authorization mismatch — probable genuine operational blocker.** `scripts/roles_and_grants.sql` explicitly revokes direct INSERT on `finance_audit_events` from `pms_app` and `pms_finance_admin` and permits SELECT only. However current application service methods still issue direct `INSERT INTO finance_audit_events` through their ordinary JdbcTemplate (e.g. `OwnerCapitalServiceImpl`, `OperatingExpenseServiceImpl`, `FixedAssetServiceImpl`, `FixedAssetDepreciationServiceImpl`, `SupplierBillPaymentServiceImpl`, `FinanceBankStatementImportServiceImpl`, `FinanceBankReconciliationMatchingServiceImpl`, `FinanceBankReconciliationSessionServiceImpl`). Full-suite failures include `permission denied for table finance_audit_events`. **Do not grant ordinary write privileges to pms_app as a shortcut**; design narrowly scoped, validated, audited server-side writers and verify cross-property isolation, rollback and actor authenticity.
2. **Auth regression expectation drift.** One older test expects `pms_app` to be refused EXECUTE on `fn_record_staff_login_attempt`; an actual attempt was rejected inside the function with a security exception. Another expects `pms_app` to be refused security audit INSERT, though the current role script explicitly grants INSERT (update/delete forbidden). Security behavior should be reviewed deliberately before changing either policy or test; deny broad access but retain intended authentication audit creation.
3. **Original synthetic end-to-end test fixture cleanup.** `EndToEndGuestLifecycleAcceptanceTest` attempted `ALTER TABLE ... DISABLE TRIGGER ALL`, which requires privileges exceeding the migration-owner role when foreign-key/system triggers exist. Isolated branch changes it to USER triggers only, preserving FK checks; needs execution on current combined schema and may still require carefully ordered data deletion.
4. **Legacy cross-version migrations and test fixtures.** Previously hardcoded `disposable_pass` test credentials conflicted with isolated CI credentials; replaced with required `TEST_FLYWAY_PASSWORD` and `TEST_AUTH_DATASOURCE_PASSWORD` for three old test classes. Clean pre-V10 migration tests now have a dedicated `v8_clean_validation_db`. The schema is now bootstrapped by real Flyway migration, including `flyway_schema_history`.
5. **Other remaining errors are unclassified until current reports reviewed**; avoid claiming all have the same cause.

## Next controlled repair sequence

1. Preserve the original combined code and failing reports (GitHub Actions retains Surefire XML/TXT artifacts).
2. Verify updated synthetic end-to-end setup and first guest/reservation/collection failure on CI. Do not weaken database roles to make the test green.
3. Implement a least-privilege finance audit-writing contract with domain validation and exhaustive negative tests before modifying the eight writers. Changes should be in isolated branch and additive Flyway migration only, with explicit compatibility/rollback planning.
4. Bring old auth tests into agreement with the *approved* current security contract, not vice versa; never use blanket privilege grants.
5. Re-run the full backend suite and browser operational acceptance before any real-data launch. Refund workflow and owner capital/expense/asset entry UI are still launch-blocking gaps.
