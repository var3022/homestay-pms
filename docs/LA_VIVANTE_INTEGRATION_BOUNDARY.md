# La Vivante integration boundary — 2026-12-13

The original `homestay-pms` is the independent full PMS development project. The currently operating La Vivante staff V1 is maintained in `var3022/la-vivante-ops` (main), with a dedicated PostgreSQL database and private local HTTPS launcher. The customer-facing website is `var3022/la-vivante-public-site` (main).

Do not merge the Ops database schema, staff authentication, accounting modules, Flyway migrations, or protected deployment settings into this PMS repository by copying files. The two backends have evolved independently and require a reviewed migration/integration plan. The live La Vivante Ops database must remain separate from `homestay-pms`.

Shared public presentation (La Vivante real property photos, room information, verified reviews and FAQ) is maintained in the public-site repository, with the Ops public pages as another implementation. No production guest-booking API, finance API or cross-repository data synchronization is currently established. The public site must not contact the owner's localhost Ops instance.

For the eventual full PMS consolidation: compare schemas, map property/room/guest/reservation IDs, preserve source transaction identities and accounting journals, validate migration on synthetic copies, and run an independently restorable backup before any live cutover. Neither a Git merge nor a shared frontend implies data synchronization.
