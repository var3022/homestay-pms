import { proxyToBackend } from "@/lib/auth/proxy";
import { financeBadRequest, validatePropertyUuid } from "@/lib/finance/proxyParams";

type Context = { params: Promise<{ propertyId: string; expenseId: string }> };

function target(propertyId: string, expenseId: string): string {
  return `/api/v1/properties/${encodeURIComponent(propertyId)}/expenses/${encodeURIComponent(expenseId)}/payments`;
}

export async function GET(request: Request, context: Context): Promise<Response> {
  const { propertyId, expenseId } = await context.params;
  if (validatePropertyUuid(propertyId) || validatePropertyUuid(expenseId)) {
    return financeBadRequest("Invalid property or expense identifier.");
  }
  if (new URL(request.url).search) return financeBadRequest("Query parameters are not allowed.");
  return proxyToBackend(request, target(propertyId, expenseId));
}

export async function POST(request: Request, context: Context): Promise<Response> {
  const { propertyId, expenseId } = await context.params;
  if (validatePropertyUuid(propertyId) || validatePropertyUuid(expenseId)) {
    return financeBadRequest("Invalid property or expense identifier.");
  }
  if (new URL(request.url).search) return financeBadRequest("Query parameters are not allowed.");
  const key = request.headers.get("Idempotency-Key");
  if (!key || key.trim().length < 8 || key.trim().length > 128) {
    return financeBadRequest("A valid Idempotency-Key (8-128 characters) is required.");
  }
  return proxyToBackend(request, target(propertyId, expenseId));
}
