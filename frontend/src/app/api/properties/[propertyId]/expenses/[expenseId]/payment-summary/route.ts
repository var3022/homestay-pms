import { proxyToBackend } from "@/lib/auth/proxy";
import { financeBadRequest, validatePropertyUuid } from "@/lib/finance/proxyParams";

type Context = { params: Promise<{ propertyId: string; expenseId: string }> };

export async function GET(request: Request, context: Context): Promise<Response> {
  const { propertyId, expenseId } = await context.params;
  if (validatePropertyUuid(propertyId) || validatePropertyUuid(expenseId)) {
    return financeBadRequest("Invalid property or expense identifier.");
  }
  if (new URL(request.url).search) return financeBadRequest("Query parameters are not allowed.");
  return proxyToBackend(request,
    `/api/v1/properties/${encodeURIComponent(propertyId)}/expenses/${encodeURIComponent(expenseId)}/payment-summary`);
}
