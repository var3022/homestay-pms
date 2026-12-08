import { proxyAccountBookRequest } from "@/lib/finance/proxyParams";

export async function GET(
  request: Request,
  context: { params: Promise<{ propertyId: string }> }
) {
  const { propertyId } = await context.params;
  return proxyAccountBookRequest(request, propertyId, "cashbook");
}
