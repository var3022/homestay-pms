import { NextResponse } from "next/server";
import { proxyToBackend } from "@/lib/auth/proxy";

const UUID_REGEX =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

const NO_STORE_HEADERS = {
  "Cache-Control": "no-store, no-cache, must-revalidate, private",
  Pragma: "no-cache",
};

export async function POST(
  request: Request,
  props: { params: Promise<{ id: string }> }
) {
  const { id } = await props.params;

  if (!id || !UUID_REGEX.test(id)) {
    return NextResponse.json(
      { error: "Invalid room assignment UUID parameter." },
      { status: 400, headers: NO_STORE_HEADERS }
    );
  }

  const idempotencyKey = request.headers.get("Idempotency-Key")?.trim();
  if (!idempotencyKey || idempotencyKey.length > 128) {
    return NextResponse.json(
      {
        error:
          "Idempotency-Key header is required and must be at most 128 characters.",
      },
      { status: 400, headers: NO_STORE_HEADERS }
    );
  }

  try {
    const cloned = request.clone();
    const body = await cloned.json();
    if (
      !body ||
      typeof body !== "object" ||
      typeof body.newRoomId !== "string" ||
      !UUID_REGEX.test(body.newRoomId)
    ) {
      return NextResponse.json(
        { error: "Invalid newRoomId. Must be a valid physical room UUID." },
        { status: 400, headers: NO_STORE_HEADERS }
      );
    }
  } catch {
    return NextResponse.json(
      { error: "Invalid JSON in request body." },
      { status: 400, headers: NO_STORE_HEADERS }
    );
  }

  return proxyToBackend(
    request,
    `/api/v1/room-assignments/${encodeURIComponent(id)}/reassign`
  );
}
