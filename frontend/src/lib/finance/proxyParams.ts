import { NextResponse } from "next/server";
import { proxyToBackend } from "@/lib/auth/proxy";
import {
  validateCustomDateRange,
  validateJournalPagination,
} from "@/lib/finance/reporting";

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

const ALLOWED_ACCOUNT_BOOK_PARAMS = new Set(["from", "to", "page", "size"]);

export async function proxyAccountBookRequest(
  request: Request,
  propertyId: string | undefined,
  bookEndpoint: "cashbook" | "bankbook"
): Promise<Response> {
  const uuidError = validatePropertyUuid(propertyId);
  if (uuidError || !propertyId) {
    return financeBadRequest(uuidError ?? "Invalid propertyId parameter.");
  }

  const url = new URL(request.url);
  if (url.searchParams.has("accountId")) {
    return financeBadRequest("Arbitrary accountId override is not supported.");
  }

  for (const key of url.searchParams.keys()) {
    if (!ALLOWED_ACCOUNT_BOOK_PARAMS.has(key)) {
      return financeBadRequest(
        `Unexpected query parameter '${key}' is not supported.`
      );
    }
  }

  const dupError = validateNoDuplicateParams(url.searchParams, [
    "from",
    "to",
    "page",
    "size",
  ]);
  if (dupError) {
    return financeBadRequest(dupError);
  }

  const range = validateRequiredFromToParams(url.searchParams);
  if ("error" in range) {
    return financeBadRequest(range.error);
  }

  const pagination = validateJournalPagination(
    url.searchParams.get("page"),
    url.searchParams.get("size")
  );
  if (pagination.error) {
    return financeBadRequest(pagination.error);
  }

  const forwarded = new URLSearchParams({
    from: range.from,
    to: range.to,
  });
  if (pagination.page !== null) {
    forwarded.set("page", String(pagination.page));
  }
  if (pagination.size !== null) {
    forwarded.set("size", String(pagination.size));
  }

  const backendPath = `/api/v1/properties/${encodeURIComponent(
    propertyId
  )}/finance/${bookEndpoint}?${forwarded.toString()}`;

  return proxyToBackend(request, backendPath);
}
