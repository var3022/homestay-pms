export type FinanceErrorKind =
  | "forbidden"
  | "not_found"
  | "config_or_validation"
  | "network";

export interface FinanceErrorState {
  kind: FinanceErrorKind;
  message: string;
}

export async function extractFinanceErrorMessage(
  response: Response,
  fallback: string
): Promise<string> {
  try {
    const ct = response.headers.get("content-type") ?? "";
    const body = ct.includes("application/json")
      ? await response.json()
      : await response.text();
    if (typeof body === "string" && body.trim()) return body.trim();
    if (body && typeof body === "object") {
      const obj = body as Record<string, unknown>;
      const candidate = obj.message ?? obj.detail ?? obj.error;
      if (typeof candidate === "string" && candidate.trim()) {
        return candidate.trim();
      }
    }
  } catch {
    // ignore parse error
  }
  return fallback;
}

export async function mapFinanceErrorResponse(
  response: Response,
  fallback: string
): Promise<FinanceErrorState> {
  if (response.status === 403) {
    return {
      kind: "forbidden",
      message:
        "Restricted access: Your staff role does not have permission to view property finance reports (ACCOUNTANT, PROPERTY_ADMIN, or SUPER_ADMIN required).",
    };
  }
  if (response.status === 404) {
    return {
      kind: "not_found",
      message:
        "Property finance report was not found or is outside your assigned scope.",
    };
  }
  const msg = await extractFinanceErrorMessage(response, fallback);
  return {
    kind: response.status === 400 ? "config_or_validation" : "network",
    message: msg,
  };
}

export async function resolveFinanceSessionPropertyId(
  onUnauthorized: () => void
): Promise<{ propertyId: string | null; error: FinanceErrorState | null }> {
  try {
    const sessionRes = await fetch("/api/auth/session", { cache: "no-store" });
    if (sessionRes.status === 401) {
      onUnauthorized();
      return { propertyId: null, error: null };
    }
    if (sessionRes.ok) {
      const sessionJson = (await sessionRes.json()) as {
        authenticated?: boolean;
        propertyId?: string | null;
      };
      if (sessionJson.authenticated === false) {
        onUnauthorized();
        return { propertyId: null, error: null };
      }
      if (sessionJson.propertyId) {
        return { propertyId: sessionJson.propertyId, error: null };
      }
    }

    const roomsRes = await fetch("/api/rooms", { cache: "no-store" });
    if (roomsRes.status === 401) {
      onUnauthorized();
      return { propertyId: null, error: null };
    }
    if (roomsRes.ok) {
      const rooms = (await roomsRes.json()) as Array<{ propertyId?: string }>;
      const distinctProps = new Set(
        Array.isArray(rooms)
          ? rooms
              .map((r) => r?.propertyId)
              .filter((id): id is string => Boolean(id))
          : []
      );
      if (distinctProps.size === 1) {
        return { propertyId: [...distinctProps][0], error: null };
      }
    }

    return {
      propertyId: null,
      error: {
        kind: "not_found",
        message: "Active property could not be resolved for this staff session.",
      },
    };
  } catch {
    return {
      propertyId: null,
      error: {
        kind: "network",
        message: "Network error while resolving active property.",
      },
    };
  }
}
