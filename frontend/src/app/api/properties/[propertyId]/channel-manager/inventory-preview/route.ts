import { proxyToBackend } from "@/lib/auth/proxy";
import { financeBadRequest, validatePropertyUuid } from "@/lib/finance/proxyParams";

export async function GET(
  request: Request,
  context: { params: Promise<{ propertyId: string }> }
) {
  const { propertyId } = await context.params;
  const invalid = validatePropertyUuid(propertyId);
  if (invalid) return financeBadRequest(invalid);

  const { searchParams } = new URL(request.url);
  const keys = [...searchParams.keys()];
  if (
    keys.some((key) => key !== "startDate" && key !== "endDate") ||
    searchParams.getAll("startDate").length !== 1 ||
    searchParams.getAll("endDate").length !== 1
  ) {
    return financeBadRequest("Exactly one startDate and endDate are required.");
  }

  const startDate = searchParams.get("startDate") ?? "";
  const endDate = searchParams.get("endDate") ?? "";
  if (
    !/^\d{4}-\d{2}-\d{2}$/.test(startDate) ||
    !/^\d{4}-\d{2}-\d{2}$/.test(endDate)
  ) {
    return financeBadRequest("Dates must be in YYYY-MM-DD format.");
  }
  const dates = new URLSearchParams({ startDate, endDate });
  return proxyToBackend(
    request,
    `/api/v1/properties/${propertyId}/channel-manager/inventory-preview?${dates.toString()}`
  );
}
