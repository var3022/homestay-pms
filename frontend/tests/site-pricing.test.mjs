import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { PACKAGES, ROOM_CATEGORIES } from "../src/app/pricingData.ts";

describe("La Vivante public pricing safeguards", () => {
  it("retains the five approved physical room categories", () => {
    assert.deepEqual(ROOM_CATEGORIES.map((room) => room.id), [
      "standard", "deluxe", "premier", "premier-balcony", "family",
    ]);
  });

  it("uses the latest approved Non-AC Room Only Standard and Deluxe prices", () => {
    const base = PACKAGES.find((item) => item.id === "non-ac-no-breakfast");
    assert.ok(base, "base package must exist");
    assert.deepEqual(base.prices.standard, { original: 1600, discounted: 1290 });
    assert.deepEqual(base.prices.deluxe, { original: 2000, discounted: 1590 });
  });

  it("never advertises a negative or above-list promotional amount", () => {
    for (const pkg of PACKAGES) {
      for (const room of ROOM_CATEGORIES) {
        const price = pkg.prices[room.id];
        assert.ok(price, `missing rate for ${pkg.id}/${room.id}`);
        assert.ok(price.discounted > 0);
        assert.ok(price.original >= price.discounted);
      }
    }
  });
});
