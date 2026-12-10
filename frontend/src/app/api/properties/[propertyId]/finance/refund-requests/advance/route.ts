import { proxyToBackend } from "@/lib/auth/proxy";
import { financeBadRequest, validatePropertyUuid } from "@/lib/finance/proxyParams";

type Context = { params: Promise<{ propertyId: string }> };

/**
 * Advance refund REQUEST ONLY; no financial posting or payout.
 * Backend validates authenticated requester, exact original receipt, reserved
 * balance and source/folio lock. Next proxy only provides cookie/CSRF boundary.
 */
export async function POST(request: Request, context: Context): Promise<Response> {
  const { propertyId } = await context.params;
  const err = validatePropertyUuid(propertyId);
  if (err) return financeBadRequest(err);
  if (new URL(request.url).search) return financeBadRequest("Unexpected query parameters.");
  const key = request.headers.get("Idempotency-Key");
  if (!key || key.length < 8 || key.length > 128) {
    return financeBadRequest("Valid 8-128 character Idempotency-Key is required.");
  }
  return proxyToBackend(request,
    `/api/v1/properties/${encodeURIComponent(propertyId)}/finance/refund-requests/advance`);
}
