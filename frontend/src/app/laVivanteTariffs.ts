/* La Vivante guest-facing tariffs, synchronized from the public website.
   Enquiry prices only; booking/accounting rates remain controlled by PMS. */
export type RoomCategoryId = "standard" | "deluxe" | "premier" | "premier-balcony" | "family";
export type PackageId = "non-ac-no-breakfast" | "non-ac-breakfast" | "ac-no-breakfast" | "ac-breakfast";
export interface PackagePricing { original: number; discounted: number; }
export interface PackageOption { id: PackageId; name: string; shortLabel: string; hasAc: boolean; hasBreakfast: boolean; extraPersonCharge: number; description: string; prices: Record<RoomCategoryId, PackagePricing>; }
export const PACKAGES: PackageOption[] = [
  {
    id: "non-ac-no-breakfast",
    name: "Non-AC / Without Breakfast",
    shortLabel: "Non-AC · Room Only",
    hasAc: false,
    hasBreakfast: false,
    extraPersonCharge: 500,
    description: "Essential stay for budget-conscious travellers seeking simple comfort.",
    prices: {
      standard: { original: 1600, discounted: 1290 },
      deluxe: { original: 2000, discounted: 1590 },
      premier: { original: 2500, discounted: 1990 },
      "premier-balcony": { original: 3000, discounted: 2490 },
      family: { original: 5000, discounted: 4490 },
    },
  },
  {
    id: "non-ac-breakfast",
    name: "Non-AC / With Breakfast",
    shortLabel: "Non-AC · Breakfast",
    hasAc: false,
    hasBreakfast: true,
    extraPersonCharge: 750,
    description: "Relaxed mornings with freshly prepared local breakfast included.",
    prices: {
      standard: { original: 2000, discounted: 1490 },
      deluxe: { original: 2500, discounted: 1990 },
      premier: { original: 3000, discounted: 2490 },
      "premier-balcony": { original: 3500, discounted: 2990 },
      family: { original: 5500, discounted: 4990 },
    },
  },
  {
    id: "ac-no-breakfast",
    name: "AC / Without Breakfast",
    shortLabel: "AC · Room Only",
    hasAc: true,
    hasBreakfast: false,
    extraPersonCharge: 1000,
    description: "Cool comfort with air-conditioning for restful afternoons and evenings.",
    prices: {
      standard: { original: 2500, discounted: 1990 },
      deluxe: { original: 3000, discounted: 2490 },
      premier: { original: 3500, discounted: 2990 },
      "premier-balcony": { original: 4000, discounted: 3490 },
      family: { original: 6000, discounted: 5490 },
    },
  },
  {
    id: "ac-breakfast",
    name: "AC / With Breakfast",
    shortLabel: "AC · Breakfast",
    hasAc: true,
    hasBreakfast: true,
    extraPersonCharge: 1250,
    description: "Complete homestay indulgence with full climate comfort and breakfast.",
    prices: {
      standard: { original: 3000, discounted: 2490 },
      deluxe: { original: 3500, discounted: 2990 },
      premier: { original: 4000, discounted: 3490 },
      "premier-balcony": { original: 4500, discounted: 3990 },
      family: { original: 6500, discounted: 5990 },
    },
  },
];


