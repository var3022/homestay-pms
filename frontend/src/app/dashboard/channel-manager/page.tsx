"use client";

import { useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { getTodayInPropertyTimezone } from "@/lib/dashboard/metrics";
import { addDaysIso } from "@/lib/reservations/calendar";
import { extractFinanceErrorMessage, resolveFinanceSessionPropertyId } from "@/lib/finance/client";

type Night = {
  date: string;
  capacity: number;
  reserved: number;
  available: number;
  oversold: boolean;
};

type RoomTypeInventory = {
  roomTypeId: string;
  roomTypeCode: string;
  roomTypeName: string;
  activeRooms: number;
  nights: Night[];
};

type InventoryPreview = {
  propertyId: string;
  startDate: string;
  endDate: string;
  externalPublishingEnabled: boolean;
  hasOversoldNights: boolean;
  roomTypes: RoomTypeInventory[];
};

export default function ChannelManagerPage() {
  const router = useRouter();
  const [propertyId, setPropertyId] = useState<string | null>(null);
  const [startDate, setStartDate] = useState(() => getTodayInPropertyTimezone());
  const [days, setDays] = useState(14);
  const [refresh, setRefresh] = useState(0);
  const [preview, setPreview] = useState<InventoryPreview | null>(null);
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(true);
  const endDate = addDaysIso(startDate, days - 1);

  useEffect(() => {
    let active = true;
    void resolveFinanceSessionPropertyId(() => {
      if (active) router.replace("/login");
    }).then(({ propertyId: id, error: err }) => {
      if (!active) return;
      setPropertyId(id);
      if (err?.message) setError(err.message);
      if (!id) setLoading(false);
    });
    return () => { active = false; };
  }, [router]);

  useEffect(() => {
    if (!propertyId) return;
    const controller = new AbortController();
    const params = new URLSearchParams({ startDate, endDate });
    void fetch(
      `/api/properties/${encodeURIComponent(propertyId)}/channel-manager/inventory-preview?${params}`,
      { cache: "no-store", signal: controller.signal }
    ).then(async (res) => {
      if (res.status === 401) {
        router.replace("/login");
        return null;
      }
      if (!res.ok) {
        throw new Error(await extractFinanceErrorMessage(res, "Inventory preview unavailable."));
      }
      return (await res.json()) as InventoryPreview;
    }).then((data) => {
      if (!controller.signal.aborted) setPreview(data);
    }).catch((cause: unknown) => {
      if (controller.signal.aborted) return;
      setPreview(null);
      setError(cause instanceof Error ? cause.message : "Inventory preview unavailable.");
    }).finally(() => {
      if (!controller.signal.aborted) setLoading(false);
    });
    return () => controller.abort();
  }, [propertyId, startDate, endDate, refresh, router]);

  const dates = preview?.roomTypes[0]?.nights.map((night) => night.date) ?? [];

  return (
    <main className="flex h-full min-h-0 flex-col overflow-hidden bg-[#f5f6f3] p-3 text-[#24382e]">
      {error && <p role="alert" className="mb-2 rounded-md border border-red-200 bg-red-50 px-3 py-2 text-sm text-red-800">{error}</p>}
      <section className="flex min-h-0 flex-1 flex-col overflow-hidden rounded-xl border border-[#e1e6df] bg-white">
        <header className="flex shrink-0 flex-wrap items-center justify-between gap-3 border-b border-[#edf0e9] px-4 py-3">
          <div>
            <h2 className="font-serif text-lg font-semibold">Nightly room inventory</h2>
            <p className="text-xs text-[#657469]">
              Read-only PMS preview. Airbnb and Agoda are not connected; no rates or rooms are being published.
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <label className="text-xs text-[#59675e]">
              From <input type="date" aria-label="Inventory start date" value={startDate}
                onChange={(event) => {
                  if (event.target.value) {
                    setLoading(true);
                    setError("");
                    setStartDate(event.target.value);
                  }
                }}
                className="ml-1 rounded-md border border-[#d6ddd4] px-2 py-1.5" />
            </label>
            <select value={days} onChange={(event) => {
                setLoading(true);
                setError("");
                setDays(Number(event.target.value));
              }}
              aria-label="Inventory preview length"
              className="rounded-md border border-[#d6ddd4] px-2 py-1.5 text-xs">
              <option value={7}>7 nights</option>
              <option value={14}>14 nights</option>
              <option value={30}>30 nights</option>
            </select>
            <button type="button" disabled={loading || !propertyId} onClick={() => { setLoading(true); setError(""); setRefresh((n) => n + 1); }}
              className="rounded-md border border-[#d6ddd4] px-3 py-1.5 text-xs disabled:opacity-50">
              Refresh
            </button>
          </div>
        </header>

        <div className="shrink-0 border-b border-[#edf0e9] px-4 py-2 text-xs text-[#536559]">
          <span className="font-semibold">External sync disabled</span>
          <span className="mx-2">·</span>
          {preview?.hasOversoldNights
            ? <span className="font-semibold text-red-700">Overbooking risk detected. Reconcile reservations before syncing.</span>
            : "PMS room availability only; OTA listing and rate-plan mapping required."}
        </div>

        <div className="min-h-0 flex-1 overflow-auto overscroll-contain">
          {loading ? (
            <p className="p-4 text-sm text-[#657469]">Loading PMS inventory…</p>
          ) : !preview ? (
            <p className="p-4 text-sm text-[#657469]">
              Inventory preview is unavailable. No OTA records have been changed.
            </p>
          ) : preview.roomTypes.length === 0 ? (
            <p className="p-4 text-sm text-[#657469]">No active PMS room types found.</p>
          ) : (
            <table className="min-w-max border-collapse text-left text-xs">
              <thead className="sticky top-0 z-10 bg-[#f8faf7]">
                <tr>
                  <th scope="col" className="sticky left-0 z-20 min-w-44 border-b border-r border-[#e1e6df] bg-[#f8faf7] px-3 py-3">
                    PMS room type
                  </th>
                  {dates.map((date) => (
                    <th key={date} scope="col" className="min-w-14 border-b border-[#e1e6df] px-2 py-3 text-center">
                      {date.slice(5)}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {preview.roomTypes.map((type) => (
                  <tr key={type.roomTypeId} className="border-b border-[#edf0e9]">
                    <th scope="row" className="sticky left-0 z-10 border-r border-[#e1e6df] bg-white px-3 py-3">
                      <span className="block font-semibold">{type.roomTypeName}</span>
                      <span className="block text-[11px] font-normal text-[#657469]">
                        {type.roomTypeCode} · {type.activeRooms} rooms
                      </span>
                    </th>
                    {type.nights.map((night) => (
                      <td key={night.date} className={
                        "px-2 py-3 text-center font-semibold " +
                        (night.oversold ? "bg-red-100 text-red-800" :
                         night.available === 0 ? "bg-amber-50 text-amber-800" : "text-[#294638]")
                      } title={
                        `${night.date}: ${night.available} available, ${night.reserved} reserved, ${night.capacity} total`
                      }>
                        {night.available}
                      </td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>

        <footer className="shrink-0 border-t border-[#edf0e9] px-4 py-2 text-[11px] text-[#657469]">
          Counts include pending, confirmed and checked-in PMS reservations. Check-out day is available.
          No inventory is sent to any OTA.
        </footer>
      </section>
    </main>
  );
}
