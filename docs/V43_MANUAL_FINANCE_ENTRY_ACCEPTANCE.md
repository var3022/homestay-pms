# Staff finance manual-entry checkpoint — 10 December 2026

**Scope:** isolated integration branch only; no PR merge, production data, deployment or real financial posting.

## Implemented frontend surfaces

- Finance overview navigation now links to `/dashboard/finance/manual-entry`.
- Authorized registration of property owners and vendors through existing backend guards.
- Owner capital form supports cash/bank, INR amount, transaction and accounting dates, bank reference and staff verification notes.
- Operating expense form supports category, cash/bank/unpaid vendor bill, vendor and invoice, evidence reference, accounting date, rationale and explicit non-capital classification attestation.
- Paid transactions and owner capital require an explicit staff checkbox confirming cash was received, bank credit verified, or payment made. The UI must not silently assert possession of cash or settlement.
- Authenticated same-origin Next.js API proxy routes for owners, owner-capital-contributions, vendors, expenses, asset-policies and fixed-assets. They enforce UUID-shaped path, narrow query parameters, and idempotency headers for financial POSTs.
- A request with unknown outcome retains its original Idempotency-Key and blocks automatic retry until staff explicitly verifies the ledger. No silent mutation replay.
- Backend remains the source of truth for property permissions, ledger posting, historical date lockout, classification checks, duplicate references and audit trail.

## CI evidence and limitations

- V38 run 48561639522: **318 frontend tests passed**, including financial API proxy CSRF/session/role/idempotency checks, TypeScript/lint/build passed; **1,325 backend tests passed (0 failures, 0 errors, 1 intentionally skipped)**.
- A later UI-only update adds the explicit settlement acknowledgment checkboxes; see the most recent V38 CI for final verification of those changes.
- **Not yet verified:** signed-in browser interaction, actual finance form posting against a running synthetic Spring/PostgreSQL deployment, human-review usability, record reconciliation after UI posting, browser-level permission and resend flow.
- **Not yet implemented/approved:** fixed-asset acquisition entry UI and asset-policy approval UI (authenticated routes only), refunds, trustworthy production profile bootstrap without explicit profile, complete real-data recovery and deployment controls.
- Public instant booking and OTA synchronization remain OFF pending separate gates.

**Decision:** do not post real data or go live on this evidence alone.
