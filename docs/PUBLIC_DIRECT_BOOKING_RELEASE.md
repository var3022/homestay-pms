# La Vivante — public direct booking rollout

**Design contract: Live search is NOT a reservation or confirmation.**

The public website was initially enquiry-only because the approved
`la-vivante-public-site` source contains enquiry components. The main PMS
has secured staff reservation APIs, but those APIs accept staff-authenticated
guest IDs and client-supplied room prices; they must **never** be made public.

## Delivered in this branch

- `GET /api/v1/public/availability` is enabled only when
  `PUBLIC_BOOKING_AVAILABILITY_ENABLED=true` on the Spring backend.
- A fixed `PUBLIC_BOOKING_PROPERTY_CODE` selects exactly one active property.
  A visitor cannot choose or enumerate other PMS properties.
- Only room category names/codes, occupancy and aggregate units are returned.
  No reservation/guest data, finance data or room numbers are returned.
- Availability is calculated by peak *nightly* demand in the requested stay
  and includes PENDING, CONFIRMED and CHECKED_IN demand. Checkout is exclusive.
- Backend only accepts stays from today up to 60 nights.
- The frontend `/api/public/availability` BFF is separately gated by
  `PUBLIC_AVAILABILITY_ENABLED=true`.
- The public search button appears only with
  `NEXT_PUBLIC_AVAILABILITY_ENABLED=true`.
- Every layer defaults to OFF. Public responses are `no-store`.
- PMS reservation create/update validation now uses the SAME peak-night
  algorithm while retaining the existing room-type pessimistic locks.

### Explicit switch-on gates (before showing live stock)

1. The public frontend must reach the intended PMS backend securely.
2. All La Vivante rooms, active/out-of-service status, reservations and
   pending reservations must be reconciled with front desk records.
3. Airbnb, Agoda and other OTA inventory must have a reliable update process
   and freshness check. **Do not claim shared live availability** if external
   OTA bookings have not been ingested.
4. Production failover/restore, monitoring, access controls, request
   throttling and public API smoke tests must be validated.
5. No direct payment should be accepted until settlement and refunds are
   reconciled with the finance journals.

## Approved customer journey and payment timing

Two independent choices are always available to the guest:

- **Enquire:** send dates, room preference and questions. No inventory hold,
  payment request or confirmed reservation is created. Staff may respond.
- **Book Now:** after a valid inventory result and authoritative server-issued
  total, the guest selects a payment option and proceeds through secure checkout.
  A booking becomes CONFIRMED only when the **required amount has been verified
  by the server** and the reservation is atomically allocated. Do not interpret
  frontend redirects, WhatsApp messages or an enquiry as payment success.

Eligibility uses the **Asia/Kolkata local calendar date at the time of the
booking**, not an arbitrary fixed 72-hour window:

- Check-in 3 or more calendar days later: customer can pay the configured
  **advance** or pay **100%** now. The remainder is due after check-in.
- Check-in 0, 1 or 2 calendar days later: **100%** is required to confirm.
- Enquiry remains available in both cases.
- The approved La Vivante default is **30% advance and 70% after check-in**.
  `PUBLIC_BOOKING_ADVANCE_PERCENT` defaults to `30` but can be overridden
  with explicit owner authorization; an invalid value disables partial payment.
- All totals, tax, payment amounts, and the status transition must be validated
  again on the **server**. These response terms are explanatory only.

The frontend presents these terms when live inventory is available; secure
checkout itself is **not yet connected** and instant booking remains disabled.

## Signed quote integrity primitive — built but not activated

`PublicBookingQuoteSigner` signs a short-lived (maximum 15-minute),
property-scoped quote containing the selected room type, stay dates,
quantity, INR total, payment choice, amount payable now and balance due.
Signature verification rejects tampered bytes, expired tokens and cross-property
use. It deliberately contains no guest PII.

This **does not establish a trusted tariff** by itself and cannot prevent
duplicate booking without persistence. A quote must only be issued *after*
a server-side, approved tariff/tax calculation, and before payment the
booking transaction must independently revalidate inventory, quote identity,
payment policy, hold expiry and verified gateway capture. A signing secret
must never be exposed to browser code or logs. There is intentionally no
public quote-issuance endpoint and no payment call yet.

## Trusted tariff to short-lived quote pipeline — implemented, not deployed

`PublicBookingRateEngine` calculates accommodation, extra-guest charges,
explicit tax and the total exclusively from a trusted property/room/package
tariff. It rejects cross-property or mismatched rates, expired date coverage,
invalid occupancy and missing tax configuration. It currently supports only a
single approved rate covering the **entire** stay; split-season date-dependent
rates need a separately reviewed nightly tariff pipeline.

`PublicBookingQuoteFactory` composes the server-calculated amount with the
30% advance / 70% balance policy (or full payment) and a 10-minute signed
quote. Tests prove near-term check-ins cannot select advance and property
mismatches are rejected.

**Important launch boundary:** This code does not yet have an approved
persisted rate catalog or public quote-issuance route. The factory only
provides integrity for values a trusted backend has already determined.
There is still no room hold, payment or booking confirmation. Do not use
static frontend pricing or customer-supplied unit prices to call the factory.
The LVQ2 signed quote now binds package code and guest count as well as the
property, room type and dates. Before real checkout, persist a durable tariff
version and selected quote record so payment can only confirm the exact stay.

## V34 internal room holds — developed, disabled by default

`V34__create_public_booking_holds.sql` creates an audited-by-transaction
temporary inventory state (ACTIVE, CONSUMED, RELEASED or EXPIRED), uniquely
keyed to the signed quote ID within one property. The table stores no
guest identity or payment card details. `pms_app` may SELECT/INSERT/UPDATE
but not DELETE, and the public has no table permissions.

`PublicBookingHoldService` is **internal only** and starts only when
`PUBLIC_BOOKING_HOLDS_ENABLED=true`, with an independently provisioned
`PUBLIC_BOOKING_QUOTE_SIGNING_SECRET` of at least 32 bytes. There is **no
public endpoint** for creating or releasing a hold. The same room-type
pessimistic lock is used by holds and staff reservations, and active unexpired
holds are counted in public inventory searches, reservation create/update,
room additions, and staff room deactivation/out-of-service capacity checks.
Expired holds automatically cease to count, even before cleanup.

Synthetic PostgreSQL tests verify last-room hold contention, same-quote
idempotency, release, public inventory updates and capacity reduction.

**V34 merge ordering:** the finance branch contains V30-V33 but the booking
branch is intentionally separate. Merge validated finance migrations V30-V33
before V34, and inspect Flyway history in the target environment. Booking CI
pulls V30-V33 from the dedicated finance branch into its disposable database
to test combined migration compatibility, without merging branches or touching
shared data. Never run V34 on live DB before this order is verified.

**Not yet a confirmed booking:** a hold is not a reservation and no charge
is attempted. Final checkout must atomically convert exactly one active,
unexpired hold to a pending reservation in the same inventory-lock
transaction, verify a provider payment and then confirm. If payment fails
or the hold expires, clear or expire the hold without falsely recognizing
revenue. A real customer cannot activate this flow yet.

## V35 approved nightly room rates — database and pricing validated

`V35__create_approved_nightly_booking_tariffs.sql` defines a
property-scoped, room-type/package-specific nightly tariff catalog.
Each approved night requires an approving operator identity, timestamp,
approval reference and explicit tax percentage. No records are preapproved
or seeded by migration. `pms_app` can **SELECT only**: it cannot approve,
edit or delete tariffs. Approved rows are protected against subsequent
mutation, and the database prevents two APPROVED rates for one room,
package and calendar night.

`PublicBookingApprovedRateService` prices each occupied night from the
approved server catalog, supports different rates/tax treatments across
nights, calculates extra guests and rejects stays with any missing
approved night. No public tariff edit or quote endpoint exists.

**Approval and release:** The owner must authorize the actual La Vivante
rates, room/package mapping, included amenities, extra-person charges and
applicable tax treatment. Static website promotional prices and
synthetic CI prices are NOT valid approved server tariffs. A separate
privileged and audited operator approval process remains to be designed.
Before public quote issuance, bind a persistent approved tariff-version
snapshot to each quote and verify all components on checkout.

**Migration order:** Finance V30-V33, then booking V34 and V35. CI tests
all migrations in that order against disposable PostgreSQL. Do not
merge or apply to live databases until production Flyway history is
reviewed and V30 security prerequisites are met.

## Server-approved checkout preparation — internal transaction only

`PublicBookingCheckoutPreparationService` now combines the approved nightly
tariff price, the customer's permitted 30%/full payment choice, a signed LVQ2
quote, and an expiring V34 inventory hold in **one Spring transaction**.
A hold conflict prevents the backend from returning a checkout preparation;
the database transaction rolls back any incomplete state. The caller must
provide trusted property/room-type identities resolved by the backend.

Verified tests cover the 30% amount and remaining balance, quote identity,
release and second-customer last-room failure against disposable PostgreSQL.
No customer HTTP endpoint has been exposed.

**Unresolved critical safety requirements:** this is not durable checkout
idempotency (a repeated new quote gets a fresh ID), not a persisted tariff
snapshot, and not a reservation or payment. The next release must bind a
durable checkout session/idempotency key, a verified payer, one payment
provider order and a single final reservation. Verify and consume the hold
under the same room-type lock before confirming and recording money.

## V36 durable checkout idempotency — internal only

`V36__create_public_checkout_sessions.sql` creates a property-scoped
checkout session keyed by the SHA-256 digest of a caller's idempotency key
(16–128 URL-safe characters); the raw key is not stored. The session records
an immutable request fingerprint and the exact signed quote, room hold ID,
split-payment amounts, tax components and expiration. It contains **no guest
PII or gateway/card information**. The constrained application role may
read/create/update sessions but may not delete them.

`PublicBookingIdempotentCheckoutService` inserts the unique key before
calling the approved-rate quote-to-hold transaction. Conflicting parallel
inserts serialize in PostgreSQL. Matching retries return the original quote,
hold, amount breakdown and expiry **without making another hold**. A changed
request using the same key, an expired/released hold, or an invalid token
fails closed. Errors roll back the idempotency row and any uncommitted holds.
This also prevents users from converting a failed payment into a new hold
under the same idempotency key without a new booking attempt.

The signed quote expiry is normalized to whole seconds so the persisted
snapshot matches the HMAC-protected token exactly.

**Limits:** This is not a payment idempotency key, not verified guest
ownership, not a rate-version audit snapshot, and not a booking
confirmation. Future checkout must bind one authenticated/verified guest,
one trusted payment provider order and one reservation ID to the session
with the same locking and uniqueness rules, and safely handle payments
arriving after a hold expires. Do not expose this service via public HTTP
until rate approvals, guest consent/abuse controls and payment callbacks
are implemented and production-like failure tests pass.

## V37 internal checkout abandonment

Cancellation now requires a verified, unexpired signed quote, the exact
property-scoped hashed idempotency key and matching persisted hold. Under one
transaction, it serializes on the room-type row, locks session then hold,
marks the hold RELEASED and the durable session CANCELLED. A repeated
cancellation is a no-op; a mismatched key or quote is rejected. The same key
can never create a fresh hold after cancellation, while a new key can
acquire the newly freed inventory. SQL V37 preserves the original quote
and financial snapshot for audit.

This **does not** cancel any real confirmed reservation or refund any
payment. No public endpoint is exposed. Booking confirmation and payment
callback handling remain blocked.

## Remaining tasks for genuine instant booking

1. **Authoritative server-side rates:** effective-date tariff and package
   policy per property/room type, taxes and extras. Never trust the website's
   static advertised prices or a client-provided unit price.
2. **Signed/persisted quote:** line items, per-night rate, occupancy, taxes,
   total and expiry; re-price when rules or inventory have changed.
3. **Guest intake:** identity and contact verification, consent, PII handling,
   anti-abuse/rate limits, and idempotent retries.
4. **Atomic booking hold:** lock inventory; create a finite-duration hold
   linked to the quote and guest; expire/release it reliably.
5. **Payment and confirmation:** verify provider webhook authenticity and
   idempotency; confirm only after verified payment (or explicitly approved
   pay-at-property policy). Never infer success from a browser redirect.
6. **OTA synchronization:** inbound reservations and outbound availability,
   retries and reconciliation. Without this, instant booking risks oversell.
7. **Cancel/refund:** guest-facing policy, automatic or reviewed refund,
   accounting entry and room release, with concurrency tests.
8. **Acceptance:** production-like tests for last-room races, duplicate
   callbacks, stale quotes, failed payments, expiry, OTA conflicts, refunds,
   network timeouts and independent backup restore.

**Do not relabel the enquiry button "Book Now" or set
`instantBookingEnabled=true` until these gates pass.**
