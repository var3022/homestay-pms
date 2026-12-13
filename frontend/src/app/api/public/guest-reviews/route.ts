import { NextResponse } from "next/server";
import reviewData from "@/data/la-vivante-google-reviews.json";

// Free manual mode: no Google Places API calls, credentials, billing, or scraping.
// Entries must be verified against their original Google reviews before import.
// A Google URL alone is not proof that a review belongs to this property.
type ManualReview = { name?: unknown; quote?: unknown; rating?: unknown; url?: unknown; date?: unknown; excerpt?: unknown; individualReviewUrlVerified?: unknown };

export async function GET() {
  const reviews = (reviewData.reviews as ManualReview[])
    .filter((item) =>
      typeof item.name === "string" && item.name.trim().length > 0 &&
      (item.quote === undefined || item.quote === null || typeof item.quote === "string") &&
      typeof item.rating === "number" && Number.isInteger(item.rating) &&
      item.rating >= 1 && item.rating <= 5 &&
      typeof item.url === "string" && /^https:\/\/(?:www\.)?(?:google\.[^/]+\/maps\/|maps\.app\.goo\.gl\/)/i.test(item.url)
    )
    .map((item) => ({
      source: "Google" as const,
      name: String(item.name).trim(),
      quote: typeof item.quote === "string" ? item.quote.trim() : "",
      rating: Number(item.rating),
      date: typeof item.date === "string" ? item.date.trim() : "",
      excerpt: item.excerpt === true,
      individualReviewUrlVerified: item.individualReviewUrlVerified === true,
      url: String(item.url),
    }));
  return NextResponse.json({ reviews, configured: true, source: "manual-verified", count: reviews.length }, {
    headers: { "Cache-Control": "public, max-age=300" },
  });
}
