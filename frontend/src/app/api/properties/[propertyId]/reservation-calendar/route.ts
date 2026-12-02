import { NextResponse } from "next/server";
import { proxyToBackend } from "@/lib/auth/proxy";

const UUID_REGEX =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export async function GET(
  request: Request,
  context: { params: Promise<{ propertyId: string }> }
) {
  const { propertyId } = await context.params;
  if (!propertyId || !UUID_REGEX.test(propertyId)) {
    return NextResponse.json(
      { error: "Invalid propertyId parameter." },
      { status: 400, headers: { "Cache-Control": "no-store, private" } }
    );
  }

  return proxyToBackend(
    request,
    `/api/v1/properties/${propertyId}/reservation-calendar`
  );
}
