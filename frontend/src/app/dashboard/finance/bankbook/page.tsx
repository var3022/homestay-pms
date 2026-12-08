"use client";

import { Suspense } from "react";
import { FinanceAccountBookView } from "@/components/finance/FinanceAccountBookView";

export default function FinanceBankbookPage() {
  return (
    <Suspense
      fallback={
        <main className="min-h-screen bg-[#f5f6f3] p-8 text-sm text-[#59675e]">
          Loading Bankbook…
        </main>
      }
    >
      <FinanceAccountBookView bookKind="bankbook" />
    </Suspense>
  );
}
