import { NextResponse } from "next/server";
import { proxyToBackend } from "@/lib/auth/proxy";

const UUID_REGEX =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

function invalidUuidResponse() {
  return NextResponse.json(
    { error: "Invalid folio UUID parameter." },
    {
      status: 400,
      headers: {
        "Cache-Control": "no-store, no-cache, must-revalidate, private",
        Pragma: "no-cache",
      },
    }
  );
}

export async function GET(
  request: Request,
  props: { params: Promise<{ folioId: string }> }
) {
  const { folioId } = await props.params;
  if (!folioId || !UUID_REGEX.test(folioId)) {
    return invalidUuidResponse();
  }
  return proxyToBackend(
    request,
    `/api/v1/folios/${encodeURIComponent(folioId)}/deposit-applications`
  );
}

export async function POST(
  request: Request,
  props: { params: Promise<{ folioId: string }> }
) {
  const { folioId } = await props.params;
  if (!folioId || !UUID_REGEX.test(folioId)) {
    return invalidUuidResponse();
  }
  return proxyToBackend(
    request,
    `/api/v1/folios/${encodeURIComponent(folioId)}/deposit-applications`
  );
}
