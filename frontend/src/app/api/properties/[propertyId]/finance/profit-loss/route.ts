import { proxyToBackend } from "@/lib/auth/proxy";
import {
  financeBadRequest,
  validatePropertyUuid,
  validateRequiredFromToParams,
} from "@/lib/finance/proxyParams";

export async function GET(
  request: Request,
  context: { params: Promise<{ propertyId: string }> }
) {
  const { propertyId } = await context.params;
  const uuidError = validatePropertyUuid(propertyId);
  if (uuidError) {
    return financeBadRequest(uuidError);
  }

  const url = new URL(request.url);
  const range = validateRequiredFromToParams(url.searchParams);
  if ("error" in range) {
    return financeBadRequest(range.error);
  }

  const forwarded = new URLSearchParams({
    from: range.from,
    to: range.to,
  });

  const backendPath = `/api/v1/properties/${encodeURIComponent(
    propertyId
  )}/finance/profit-loss?${forwarded.toString()}`;

  return proxyToBackend(request, backendPath);
}
