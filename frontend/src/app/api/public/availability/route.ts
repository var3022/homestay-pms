import { NextResponse } from "next/server";
import { getBackendBaseUrl } from "@/lib/auth/backend";

const DATE = /^\d{4}-\d{2}-\d{2}$/;

/**
 * Public read-only BFF. Never proxies staff cookies/JWT, user-selected property
 * identifiers, or arbitrary upstream URLs. Fails closed until enabled.
 */
export async function GET(request: Request): Promise<Response> {
  const headers = { "Cache-Control": "no-store, max-age=0", "X-Robots-Tag": "noindex" };
  if (process.env.PUBLIC_AVAILABILITY_ENABLED !== "true") {
    return NextResponse.json({ error: "Live availability is not enabled." }, { status: 503, headers });
  }
  const url = new URL(request.url);
  const checkIn = url.searchParams.get("checkIn");
  const checkOut = url.searchParams.get("checkOut");
  if (!checkIn || !checkOut || !DATE.test(checkIn) || !DATE.test(checkOut)) {
    return NextResponse.json({ error: "Valid check-in and check-out dates are required." },
      { status: 400, headers });
  }
  const upstream = new URL("/api/v1/public/availability", getBackendBaseUrl());
  upstream.searchParams.set("checkIn", checkIn);
  upstream.searchParams.set("checkOut", checkOut);

  try {
    const response = await fetch(upstream, {
      headers: { Accept: "application/json" },
      cache: "no-store",
      signal: AbortSignal.timeout(8000),
    });
    if (!response.ok) {
      return NextResponse.json(
        { error: response.status === 400 ? "Please verify your selected dates." : "Live availability is temporarily unavailable." },
        { status: response.status === 400 ? 400 : 503, headers }
      );
    }
    const data: unknown = await response.json();
    return NextResponse.json(data, { status: 200, headers });
  } catch {
    return NextResponse.json(
      { error: "Live availability is temporarily unavailable." },
      { status: 503, headers }
    );
  }
}
