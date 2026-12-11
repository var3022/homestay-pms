# Guest refunds: isolated safety foundation

Status: **NOT AN EXECUTABLE REFUND WORKFLOW. NO REFUND API. NO MONEY MOVEMENT.**

The existing receipt paths post advance money to Guest Advance Liability (2100), while
settled Guest AR is credited to Receivables (1100). Reversals must preserve this
difference. Cancelling a reservation is NOT sufficient to pay out a refund.

## V49 registered-bank source binding

- For bank refunds, the verifier must select a registered, active property
  bank account whose ledger mapping is exactly 1020 (the V48 payout credit
  account). Unknown, inactive, foreign-property or other-GL banks fail closed.
  Cash refunds must not identify any bank account.
- The exact `bank_account_id` / GL pair is written to an immutable,
  property-scoped evidence table linked to the one disbursement and the actual
  posted bank-credit journal line.
- `pms_app` may call only the V49 bank-aware payout function. Direct V48
  execution is revoked, preventing bank identity checks from being bypassed.
- Staff choose from active registered banks via a property-authorized GET;
  the UI does not accept free-form bank references.
- **Limitation:** only GL 1020 is eligible; refunds from a second bank mapped
  to any different GL require a dedicated account-selection posting upgrade.
  Do not record those payouts to 1020 as a workaround.

## V45–V49 executable, strictly isolated manual advance refund workflow

**Not live.** These draft migrations and staff routes remain unmerged and
cannot touch a production database without approved release and real-data
recovery testing.

- **V45** creates an independently property-authorized, source-bound
  `UNAPPLIED_ADVANCE` request function. It locks the guest folio, checks
  the precise original receipt and folio outstanding liability, subtracts
  all pending/approved/posted-refund reservations and retains a unique
  idempotency key. Settled receivable/AR-credit refunds are **not enabled**.
- **V46** adds a separately authenticated administrative decision function.
  Approving rechecks available liabilities under the same folio lock.
  Self-approval and more than one distinct decision fail. A decision alone
  never transfers money or posts to the general ledger.
- **V47** refuses later deposit applications that would consume funds
  reserved for guest advance refunds. Existing and pending refund amounts
  remain included in the reserved amount even after manual settlement,
  preventing double refunds of the same historical receipt.
- **V48** records an **already externally paid** cash or bank advance refund.
  It requires independent staff verification distinct from the requester
  and approver, an approved request, positive source liability, an OPEN
  accounting period and unlocked date. It posts one atomic balanced journal:
  Dr Guest Advance Liability (2100); Cr Cash (1010) or Bank (1020).
  The evidence table is immutable, source-linked and has a unique original
  request and bank debit reference. The application role cannot directly
  insert/update/delete the evidence.
- The staff pages `/dashboard/finance/refund-requests/new`,
  `/[requestId]/review`, and `/[requestId]/verified-payout` mirror those
  three operations, with explicit warnings that payouts are NEVER initiated.
  The final action records only confirmed real-world disbursement.
- A focused disposable PostgreSQL integration test verifies request
  replay/overdraft refusal, self-review denial, independent approval,
  payout verification denial, exact Dr 2100 / Cr 1020 journal and
  duplicate-payout prevention. The full regression must also pass.

**Remaining before production:** independent multi-staff signed-in browser
acceptance, concurrent double-post stress test, real bank-statement
reconciliation and evidence review, accounting period/restore scenarios,
refunds against approved earned-charge credits (separate policy), and
production database migration/backup/rollback approval. DO NOT assume
a review decision or an HTTP 201 means money actually left the bank.
Transactions booked here must match an independently confirmed cash
handover or bank debit.

## Staff refund evidence page — source and payout audit view

- The staff page `/dashboard/finance/refund-requests` displays the latest 100
  requests and their review evidence for the session's authorized property.
- `/api/properties/[propertyId]/finance/refund-requests` exposes **GET only**,
  validates the property UUID, disallows query overrides and uses the session
  proxy. The backend still enforces finance reporting RBAC independently.
- Frontend proxy tests verify denied/anonymous requests, property scoping
  and preservation of backend 403. No controls issue requests, decisions,
  journal reversals, or payments.
- This page distinguishes the review decision from an independently verified posted payout; approval alone never implies bank settlement.

## Read-only staff finance evidence endpoint

- `GET /api/v1/properties/{propertyId}/finance/refund-requests` is
  read-only, lists at most 100 newest requests and joined review decisions,
  and requires the existing property-scoped finance reporting authorization.
- The SQL query is parameterized by the authorized property ID. A denied
  request cannot execute the query; this is checked by a unit test.
- The endpoint does not display payout details or issue any financial mutation.
  It is not a complete approval or settlement UI. The feature branch requires
  V43 and V44 to be migrated before this endpoint is usable.

## V44 independent review evidence — non-executable

- V44 adds append-only `guest_refund_review_decisions` with at most one
  `APPROVED` or `REJECTED` decision per original request and property.
- A database trigger validates an active, unlocked reviewer holding
  `PROPERTY_ADMIN` on the request property or global `SUPER_ADMIN`.
  It also refuses self-review, unknown/non-UUID request authors, and
  review requests not in the pending state.
- The evidence table is **read-only to the runtime application role** and
  does not change the request status, hold any balance, approve a gateway
  operation, issue a payment, or post an accounting reversal.
- These records alone cannot authorize a refund; final authenticated API
  integration must enforce property-scoped permissions and transaction locking.
- CI must verify the V44 schema, unique decision constraint, review trigger
  and read-only runtime permissions on a disposable database.

## V43 schema checkpoint — non-executable

- V43 creates `guest_refund_requests`, an append-only evidence table containing property,
  folio, original posted advance/AR collection, amount, reason, evidence, requester and
  idempotency request key. A composite property FK and source validation trigger bind
  the original payment to the selected folio.
- Only `PENDING_REVIEW` exists in this migration. There are no approval, payout,
  reversal or posted refund rows. The runtime application role has **SELECT only**,
  with no INSERT/UPDATE/DELETE privileges, and the trigger rejects changes.
- In the feature branch only, disposable Flyway bootstrap expects V43 and checks
  the installed schema and grant boundaries. This migration is NOT approved for
  any real database or integration merge.
- This evidence table by itself does not reserve a refundable balance and does
  not make a guest refund safe to release.

## Additional non-executable review controls

- `GuestRefundRolePolicy` is a non-executable role-design reference: front-desk and administrators may propose refunds; only administrators may independently review or disburse.
- The central `StaffOperation` RBAC policy remains unchanged to avoid merging conflicting finance and refund authorization changes. Before enabling any endpoint, implement corresponding centrally enforced, property-scoped operations.
- `GuestRefundReview` preserves source, property, folio, original payment, exact INR amount and request author. It only models independent approval/rejection; requests are single-review, with no self-review.
- Unit tests cover denied roles, requester/reviewer separation and invalid payment references. **These are pure Java checks, not authenticated HTTP enforcement or persisted workflow guarantees.**
- Before activation, the DB-backed implementation must enforce actor separation under lock, source-payment property binding, and payout approval/reconciliation. If only one administrator exists, the business must establish a safe independent approval procedure; the model does not waive separation.

## Scope of current foundation

`GuestRefundEligibility` is a pure INR two-decimal arithmetic guard with
source-specific balances. It rejects over-refunds and inconsistent inputs. It
does NOT read authoritative ledger values, authorize staff, approve refunds,
make journal entries, release funds or call any payment gateway.

- Unapplied advance bound = posted advance receipts - posted deposit applications
  - prior posted advance refunds, under one locked folio/reservation transaction.
  Because V18 deposit applications are linked to a specific `advance_receipt_id`,
  enforce **both** the folio-wide liability ceiling and the remaining balance
  of the exact original advance receipt (`GuestRefundEligibility.remainingOriginalAdvanceReceipt`).
  Never refund one receipt using another receipt's unapplied funds.
- AR-based refund requires a separately justified, approved and POSTED guest
  credit/charge-reversal record; it cannot be inferred solely from collections.
  Bound = posted refundable AR credits - prior posted AR refunds, further limited
  by actual posted AR collections.
- These are **preconditions**, not an instruction to transfer money.

## Mandatory implementation before any refund can be enabled

1. Define a durable refund request and approval trail, property/folio/source
   reference, original receipt/collection, reason and evidence; ensure strict
   property-scoped role separation for approval and disbursement.
2. Define the precise earned-charge correction / credit-note model before
   allowing AR refunds. Never reverse revenue or reopen a closed period
   silently. Any reversal must reference an original posted transaction.
3. Add forward-only Flyway migrations after reviewing deployed history;
   DB constraints and permissions must protect against direct SQL bypass.
4. For each refund, lock the parent reservation/folio and exact original
   payment. Calculate cumulative prior POSTED and pending/in-flight refunds
   under lock; reserve balance before attempting any bank/gateway action.
5. Keep gateway request idempotency, payout reconciliation, settlement proof
   and unknown-outcome recovery separate from HTTP request idempotency.
   An HTTP timeout must not create a second refund.
6. Journal posts must be balanced and immutable. Unapplied deposit refund:
   Dr 2100 / Cr verified Cash (1010) or Bank (1020). AR credit refunds
   need a correctly approved credit or reversal before settlement; do not
   fabricate a receivable or reduce earned revenue without documentation.
7. Respect historical accounting locks, timezone and date policies.
   Test concurrent double refunds, cross-property denial, partially applied
   advances, partially settled AR, cash/bank verification, rollback,
   reversal of cancelled booking and restore/replay behavior.
8. Integrate with folio financial summary and reconciliation reporting
   before launch, preserving outstanding/deposit balances exactly.

**No production enablement, no live refunds, and no merge until all gates pass.**
