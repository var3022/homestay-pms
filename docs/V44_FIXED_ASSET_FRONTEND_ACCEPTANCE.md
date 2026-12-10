# Fixed asset policy + acquisition frontend checkpoint (isolated integration branch)

Date: 2026-12-10. No production deployment, merge, or real guest/finance mutation.

## Delivered

- `/dashboard/finance/fixed-assets`: property-scoped asset register with actual owner-verified cash/bank acquisition posting.
- Uses authenticated Next.js same-origin backend proxies for `/asset-policies`, `/fixed-assets`, and `/vendors` with strict path/query checks and required Idempotency-Key for financial writes.
- Restricts acquisition POST until an applicable, formally **APPROVED** capitalization policy with **GROSS_CAPITALIZATION_APPROVED** tax basis and **STRAIGHT_LINE** depreciation exists. Does not silently create or approve a policy.
- Policy approval panel requires an authorized human to enter rule rationale, threshold, repairs vs capital classification, in-service and salvage conventions, all eight category useful lives, an evidence reference and a positive attestation verifying the property's tax status. Backend independently guards property permissions, policy eligibility, role, tax configuration and dates.
- Asset purchase requires evidence reference, amount, dates, useful life from approved policy and explicit cash disbursement / bank debit confirmation.
- Unknown mutation outcome blocks automatic replay, preserves transaction idempotency identity, and directs staff to check journal/asset register before attempting the same request.
- Finance navigation exposes the screen on desktop and mobile.
- Frontend route tests include 401 unauthenticated, 403 unauthorized, CSRF rejection, property-scoped forwarding, strict query handling and stable idempotency for asset policy/acquisition POSTs.

## Verification and outstanding release gates

- Changes are on `integration/v38-disposable-validation`; CI checks are triggered by latest functional commit `28f4f6b6e5f81ae055737ed6d8a4772be17d8591`. Do not claim this revision passes until GitHub Actions confirms it.
- Passing backend integration coverage from earlier V42 run verifies policy, acquisition, depreciation, journal and permission boundaries on synthetic PostgreSQL data.
- Browser-to-real-Spring-application financial posting and human UAT remain pending.
- **Important:** If a property is tax-registered or needs input tax-credit splitting, current backend deliberately blocks gross capitalization; never bypass this policy/tax safeguard to enable posting.
- Refund/reversal workflow, fail-closed default deployment profile, vetted unified release candidate, real-data backup restore and operator acceptance are still launch blockers.
