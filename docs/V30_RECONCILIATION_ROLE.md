# V30 bank reconciliation finalization — isolated execution role

**Status: development only. Do not deploy V30 until integration and authorization tests pass.**

## Why a separate connection exists

The ordinary `pms_app` database identity must not be able to invoke a
`SECURITY DEFINER` function that changes finalized accounting state. The SQL
function receives an application-supplied actor name; that value alone is not
proof of HTTP authorization. V30 therefore restricts finalization to the
independently credentialed `pms_recon` database role.

## Provisioning

1. In an isolated/staging PostgreSQL database that already has V1-V29,
   execute `scripts/pre_v30_reconciliation_role.sql` as a PostgreSQL DBA
   **before** applying V30. It creates and validates the independent role,
   with no password embedded. Do not run the full role/grants consolidation
   script in place of this pre-V30 step.
2. Set a strong, distinct password using your secret manager or PostgreSQL's
   interactive `\\password pms_recon`; never commit it.
3. Apply the V30 Flyway migration using `pms_admin` only after prior migrations
   and required roles are in place.
4. For the relevant runtime deployment, configure:
   - `RECONCILIATION_DATASOURCE_ENABLED=true`
   - `RECONCILIATION_DATASOURCE_URL=jdbc:postgresql://<host>:<port>/<database>`
   - `RECONCILIATION_DATASOURCE_USERNAME=pms_recon`
   - `RECONCILIATION_DATASOURCE_PASSWORD=<secret>`
5. Keep the feature disabled (default) until provisioning and access controls
   have been verified.

The application deliberately returns **503** for finalization when this
connection is not configured. It must never retry via the `pms_app` pool.

## Database access checks

In the isolated database, verify with real credentialed connections:

- `pms_app` **cannot EXECUTE** `fn_finalize_bank_reconciliation_session`.
- `pms_recon` can execute that function but cannot directly read or modify
  finance tables, staff password hashes or refresh tokens.
- `pms_recon` cannot `SET ROLE pms_admin` or `SET ROLE pms_app`.
- Passing a forged `p_actor` through `pms_app` cannot finalize a session.
- A properly authenticated application request finalizes once, replays
  idempotently, and leaves a single audit record.

## Tests

`FinanceBankReconciliationFinalizationIntegrationTest` now expects an
isolated `pms_recon` account. Set `TEST_RECONCILIATION_PASSWORD` separately
from `TEST_DATASOURCE_PASSWORD` and `TEST_FLYWAY_PASSWORD`. Use the test
database on a non-default port; the safety initializer prohibits port 5432
and production-like loopback names.

The CI compile workflow validates Java source and test compilation, **not**
PostgreSQL integration behavior. Do not interpret a green compile as approval
to run Flyway against live accounting data.

## Migration safety

V30 is a forward-only migration. If V30 has already been applied to a shared
database, do not edit its historical contents there; create a follow-up V31
migration to change permissions. Do not apply this in production before
checking the target database's Flyway history.
