import { proxyToBackend } from "@/lib/auth/proxy";
import { financeBadRequest, validatePropertyUuid } from "@/lib/finance/proxyParams";

type Context = { params: Promise<{ propertyId: string }> };

/**
 * Read-only refund evidence. No posting or review endpoints exist here.
 * Backend remains authoritative for property-scoped finance report RBAC.
 */
export async function GET(request: Request, context: Context): Promise<Response> {
  const { propertyId } = await context.params;
  const error = validatePropertyUuid(propertyId);
  if (error) return financeBadRequest(error);
  if (new URL(request.url).search) {
    return financeBadRequest("Query parameters are not supported for refund evidence.");
  }
  return proxyToBackend(request,
    `/api/v1/properties/${encodeURIComponent(propertyId)}/finance/refund-requests`);
}
