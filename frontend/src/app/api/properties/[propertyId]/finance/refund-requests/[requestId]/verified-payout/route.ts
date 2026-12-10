import { proxyToBackend } from "@/lib/auth/proxy";
import { financeBadRequest, validatePropertyUuid } from "@/lib/finance/proxyParams";

type Context = { params: Promise<{ propertyId: string; requestId: string }> };

/** Records an external payout already completed and independently verified;
 * no transfer or payment gateway is called.
 */
export async function POST(request: Request, context: Context): Promise<Response> {
  const { propertyId, requestId } = await context.params;
  if (validatePropertyUuid(propertyId) || validatePropertyUuid(requestId)) {
    return financeBadRequest("Invalid property or refund request ID.");
  }
  if (new URL(request.url).search) return financeBadRequest("Query parameters are not allowed.");
  return proxyToBackend(request,
    `/api/v1/properties/${encodeURIComponent(propertyId)}/finance/refund-requests/${encodeURIComponent(requestId)}/verified-payout`);
}
