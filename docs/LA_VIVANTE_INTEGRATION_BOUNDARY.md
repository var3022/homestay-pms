# La Vivante integration boundary — 2026-12-13

The original `homestay-pms` is the independent full PMS development project. The currently operating La Vivante staff V1 is maintained in `var3022/la-vivante-ops` (main), with a dedicated PostgreSQL database and private local HTTPS launcher. The customer-facing website is `var3022/la-vivante-public-site` (main).

Do not merge the Ops database schema, staff authentication, accounting modules, Flyway migrations, or protected deployment settings into this PMS repository by copying files. The two backends have evolved independently and require a reviewed migration/integration plan. The live La Vivante Ops database must remain separate from `homestay-pms`.

Shared public presentation (La Vivante real property photos, room information, verified reviews and FAQ) is maintained in the public-site repository, with the Ops public pages as another implementation. No production guest-booking API, finance API or cross-repository data synchronization is currently established. The public site must not contact the owner's localhost Ops instance.

For the eventual full PMS consolidation: compare schemas, map property/room/guest/reservation IDs, preserve source transaction identities and accounting journals, validate migration on synthetic copies, and run an independently restorable backup before any live cutover. Neither a Git merge nor a shared frontend implies data synchronization.

## Update — 2026-12-19: reviewed Channel Manager code synchronization

The **read-only Channel Manager Phase 1** is copied from
`var3022/la-vivante-ops/main` commit
`6558fbe19c8cf87ec596733428e2788f6c702439` into this independent full PMS:

- `ChannelInventoryCalculator` pure overnight capacity accounting and unit tests;
- `ChannelInventoryPreviewService`, with property-scoped authorization and
  a read-only repeatable-read PostgreSQL snapshot;
- `ChannelInventoryPreviewController` GET-only API;
- frontend authenticated proxy and `/dashboard/channel-manager` preview;
- dashboard navigation action.

No Ops Flyway files, stored booking records, passwords, CMS, payment or
accounting tables were brought across. This remains an independently
deployed database; it does **not** replicate reservations from La Vivante Ops.
The exact same hotel room on two separate PMS databases is **not**
synchronized and must never be published as live OTA availability without
a single authoritative reservation database and tested conflict prevention.

**Not yet implemented** in either PMS: Airbnb/Agoda provider authorization,
room/rate mapping, inbound reservation inbox, transactional OTA outbox, live
ARI publication, webhook/polling reconciliation, or automatic bidirectional
booking synchronization. Do not expose the preview API publicly or connect
the public website directly to a private staff PMS backend.

The separate `la-vivante-public-site` remains the authoritative
public-facing presentation (room prices, original photographs, enquiry
form, FAQ and verified reviews). It must remain enquiry-only until an
approved, authenticated **public** booking/availability integration is
delivered. Code synchronization is not database or content synchronization.

Before any live multi-property merger, reconcile reservation, property,
room-type, guest and finance identities on synthetic copies, verify all
Flyway upgrade paths, preserve audit history, and demonstrate backup restore.
