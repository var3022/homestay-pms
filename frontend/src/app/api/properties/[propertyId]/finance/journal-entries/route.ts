import { proxyToBackend } from "@/lib/auth/proxy";
import {
  financeBadRequest,
  validateNoDuplicateParams,
  validatePropertyUuid,
  validateRequiredFromToParams,
} from "@/lib/finance/proxyParams";
import { validateJournalPagination } from "@/lib/finance/reporting";

export async function GET(
  request: Request,
  context: { params: Promise<{ propertyId: string }> }
) {
  const { propertyId } = await context.params;
  const uuidError = validatePropertyUuid(propertyId);
  if (uuidError) {
    return financeBadRequest(uuidError);
  }

  const url = new URL(request.url);
  const dupError = validateNoDuplicateParams(url.searchParams, [
    "accountCode",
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

  const accountCode = url.searchParams.get("accountCode");
  if (accountCode !== null && accountCode.trim() !== "") {
    forwarded.set("accountCode", accountCode.trim());
  }
  if (pagination.page !== null) {
    forwarded.set("page", String(pagination.page));
  }
  if (pagination.size !== null) {
    forwarded.set("size", String(pagination.size));
  }

  const backendPath = `/api/v1/properties/${encodeURIComponent(
    propertyId
  )}/finance/journal-entries?${forwarded.toString()}`;

  return proxyToBackend(request, backendPath);
}
