import { NextResponse } from "next/server";
import { proxyToBackend } from "@/lib/auth/proxy";
import { isValidIsoDate } from "@/lib/finance/reporting";

const UUID_REGEX =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const ALLOWED_PRESETS = new Set(["TODAY", "THIS_MONTH", "LAST_MONTH", "CUSTOM"]);

const NO_STORE_HEADERS = {
  "Cache-Control": "no-store, no-cache, must-revalidate, private",
  Pragma: "no-cache",
};

function badRequest(error: string) {
  return NextResponse.json({ error }, { status: 400, headers: NO_STORE_HEADERS });
}

export async function GET(
  request: Request,
  context: { params: Promise<{ propertyId: string }> }
) {
  const { propertyId } = await context.params;
  if (!propertyId || !UUID_REGEX.test(propertyId)) {
    return badRequest("Invalid propertyId parameter.");
  }

  const url = new URL(request.url);
  const forwarded = new URLSearchParams();

  const preset = url.searchParams.get("preset");
  if (preset !== null && preset.trim() !== "") {
    const normalized = preset.trim().toUpperCase();
    if (!ALLOWED_PRESETS.has(normalized)) {
      return badRequest(
        "Invalid preset parameter. Supported presets: TODAY, THIS_MONTH, LAST_MONTH, CUSTOM."
      );
    }
    forwarded.set("preset", normalized);
  }

  for (const key of ["from", "to", "asOf"] as const) {
    const raw = url.searchParams.get(key);
    if (raw !== null && raw.trim() !== "") {
      const trimmed = raw.trim();
      if (!isValidIsoDate(trimmed)) {
        return badRequest(`Invalid '${key}' calendar date (expected YYYY-MM-DD).`);
      }
      forwarded.set(key, trimmed);
    }
  }

  const fromVal = forwarded.get("from");
  const toVal = forwarded.get("to");
  if (fromVal && toVal && fromVal > toVal) {
    return badRequest("'from' date must not be after 'to' date.");
  }

  const queryString = forwarded.toString();
  const backendPath = `/api/v1/properties/${encodeURIComponent(
    propertyId
  )}/finance/dashboard${queryString ? `?${queryString}` : ""}`;

  return proxyToBackend(request, backendPath);
}
