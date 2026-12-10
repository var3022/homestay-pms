import { proxyToBackend } from "@/lib/auth/proxy";
import { financeBadRequest, validatePropertyUuid } from "@/lib/finance/proxyParams";

type Context = { params: Promise<{ propertyId: string }> };
const backendBase = "/api/v1/properties/";

function target(propertyId: string): string {
  return `${backendBase}${encodeURIComponent(propertyId)}/owner-capital-contributions`;
}

export async function GET(request: Request, context: Context): Promise<Response> {
  const { propertyId } = await context.params;
  const error = validatePropertyUuid(propertyId);
  if (error) return financeBadRequest(error);
  const params = new URL(request.url).searchParams;
  if ([...params.keys()].some((key) => key !== "ownerId") || params.getAll("ownerId").length > 1) {
    return financeBadRequest("Unsupported or duplicate query parameter.");
  }
  const value = params.get("ownerId");
  if (value && validatePropertyUuid(value)) return financeBadRequest("Invalid ownerId.");
  const query = value ? `?ownerId=${encodeURIComponent(value)}` : "";
  return proxyToBackend(request, target(propertyId) + query);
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
