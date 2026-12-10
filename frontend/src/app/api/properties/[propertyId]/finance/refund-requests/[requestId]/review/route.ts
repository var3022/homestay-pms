import { proxyToBackend } from "@/lib/auth/proxy";
import { financeBadRequest, validatePropertyUuid } from "@/lib/finance/proxyParams";

type Context = { params: Promise<{ propertyId: string; requestId: string }> };

/**
 * Independent review EVIDENCE ONLY. It never posts a refund or bank payment.
 */
export async function POST(request: Request, context: Context): Promise<Response> {
  const { propertyId, requestId } = await context.params;
  const invalidProperty = validatePropertyUuid(propertyId);
  const invalidRequest = validatePropertyUuid(requestId);
  if (invalidProperty || invalidRequest) {
    return financeBadRequest("Invalid property or refund request ID.");
  }
  if (new URL(request.url).search) return financeBadRequest("Unexpected query parameters.");
  return proxyToBackend(request,
    `/api/v1/properties/${encodeURIComponent(propertyId)}/finance/refund-requests/${encodeURIComponent(requestId)}/review`);
}
