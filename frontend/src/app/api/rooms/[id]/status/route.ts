import { NextResponse } from "next/server";
import { proxyToBackend } from "@/lib/auth/proxy";

const UUID_REGEX =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

const ALLOWED_OPERATIONAL_STATUSES = new Set([
  "AVAILABLE",
  "OUT_OF_SERVICE",
]);

export async function PATCH(
  request: Request,
  props: { params: Promise<{ id: string }> }
) {
  const { id } = await props.params;

  if (!id || !UUID_REGEX.test(id)) {
    return NextResponse.json(
      { error: "Invalid room UUID parameter." },
      {
        status: 400,
        headers: {
          "Cache-Control": "no-store, no-cache, must-revalidate, private",
          Pragma: "no-cache",
        },
      }
    );
  }

  // Pre-validate JSON body and operational RoomStatus (never expose OCCUPIED)
  try {
    const cloned = request.clone();
    const body = await cloned.json();
    if (
      !body ||
      typeof body !== "object" ||
      typeof body.status !== "string" ||
      !ALLOWED_OPERATIONAL_STATUSES.has(body.status)
    ) {
      return NextResponse.json(
        {
          error:
            "Invalid status. Allowed values: AVAILABLE, OUT_OF_SERVICE.",
        },
        {
          status: 400,
          headers: {
            "Cache-Control": "no-store, no-cache, must-revalidate, private",
            Pragma: "no-cache",
          },
        }
      );
    }
  } catch {
    return NextResponse.json(
      { error: "Invalid JSON in request body." },
      {
        status: 400,
        headers: {
          "Cache-Control": "no-store, no-cache, must-revalidate, private",
          Pragma: "no-cache",
        },
      }
    );
  }

  return proxyToBackend(
    request,
    `/api/v1/rooms/${encodeURIComponent(id)}/status`
  );
}
