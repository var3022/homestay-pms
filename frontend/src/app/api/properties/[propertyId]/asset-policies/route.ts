import { proxyToBackend } from "@/lib/auth/proxy";
import { financeBadRequest, validatePropertyUuid } from "@/lib/finance/proxyParams";

type Context = { params: Promise<{ propertyId: string }> };
const backendBase = "/api/v1/properties/";

function target(propertyId: string): string {
  return `${backendBase}${encodeURIComponent(propertyId)}/asset-policies`;
}

export async function GET(request: Request, context: Context): Promise<Response> {
  const { propertyId } = await context.params;
  const error = validatePropertyUuid(propertyId);
  if (error) return financeBadRequest(error);
  const params = new URL(request.url).searchParams;
  if ([...params.keys()].length) return financeBadRequest("Query parameters are not supported.");
  return proxyToBackend(request, target(propertyId));
}

export async function POST(request: Request, context: Context): Promise<Response> {
  const { propertyId } = await context.params;
  const error = validatePropertyUuid(propertyId);
  if (error) return financeBadRequest(error);
  if (new URL(request.url).search) return financeBadRequest("Query parameters are not permitted for financial posting.");
  const key = request.headers.get("Idempotency-Key");
  if (!key || key.trim().length < 8 || key.trim().length > 128) {
    return financeBadRequest("A valid Idempotency-Key (8-128 characters) is required.");
  }
  return proxyToBackend(request, target(propertyId));
}
