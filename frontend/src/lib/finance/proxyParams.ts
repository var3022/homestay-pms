import { NextResponse } from "next/server";
import { validateCustomDateRange } from "@/lib/finance/reporting";

const UUID_REGEX =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export const FINANCE_NO_STORE_HEADERS = {
  "Cache-Control": "no-store, no-cache, must-revalidate, private",
  Pragma: "no-cache",
};

export function financeBadRequest(error: string): NextResponse {
  return NextResponse.json(
    { error },
    { status: 400, headers: FINANCE_NO_STORE_HEADERS }
  );
}

export function validatePropertyUuid(propertyId: string | undefined): string | null {
  if (!propertyId || !UUID_REGEX.test(propertyId)) {
    return "Invalid propertyId parameter.";
  }
  return null;
}

export function validateNoDuplicateParams(
  searchParams: URLSearchParams,
  keys: readonly string[]
): string | null {
  for (const key of keys) {
    if (searchParams.getAll(key).length > 1) {
      return `Duplicate '${key}' query parameter is not permitted.`;
    }
  }
  return null;
}

export function validateRequiredFromToParams(
  searchParams: URLSearchParams
): { from: string; to: string } | { error: string } {
  const dupError = validateNoDuplicateParams(searchParams, ["from", "to"]);
  if (dupError) {
    return { error: dupError };
  }
  const from = searchParams.get("from")?.trim() ?? "";
  const to = searchParams.get("to")?.trim() ?? "";
  const err = validateCustomDateRange(from, to);
  if (err) {
    return { error: err };
  }
  return { from, to };
}
