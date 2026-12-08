"use client";

import { Suspense } from "react";
import { FinanceAccountBookView } from "@/components/finance/FinanceAccountBookView";

export default function FinanceCashbookPage() {
  return (
    <Suspense
      fallback={
        <main className="min-h-screen bg-[#f5f6f3] p-8 text-sm text-[#59675e]">
          Loading Cashbook…
        </main>
      }
    >
      <FinanceAccountBookView bookKind="cashbook" />
    </Suspense>
  );
}
