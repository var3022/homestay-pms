import { proxyToBackend } from "@/lib/auth/proxy";
import { financeBadRequest, validatePropertyUuid } from "@/lib/finance/proxyParams";

type Context = { params: Promise<{ propertyId: string }> };

/** Read-only registered-bank chooser for verified guest refund accounting.
 * The reconciliation API independently enforces property-scoped permissions.
 */
export async function GET(request: Request, context: Context): Promise<Response> {
  const { propertyId } = await context.params;
  const invalid = validatePropertyUuid(propertyId);
  if (invalid) return financeBadRequest(invalid);
  if (new URL(request.url).search) return financeBadRequest("Query parameters are not permitted.");
  return proxyToBackend(request,
    `/api/v1/properties/${encodeURIComponent(propertyId)}/finance/reconciliation/bank-accounts`);
}
