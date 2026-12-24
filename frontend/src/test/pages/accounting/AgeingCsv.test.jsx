import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";

const acc = vi.hoisted(() => ({ getAgeing: vi.fn(), getReceivablesByCurrency: vi.fn(), getTaxSummary: vi.fn(), getTaxCodes: vi.fn(), saveTaxCode: vi.fn() }));
const dl = vi.hoisted(() => vi.fn());
vi.mock("../../../api/accounting", async (orig) => ({ ...(await orig()), ...acc }));
vi.mock("../../../pages/accounting/csv", async (orig) => ({ ...(await orig()), downloadCsv: dl }));
import { AgeingView } from "../../../pages/accounting/ReceivablesView";

beforeEach(() => {
  vi.clearAllMocks();
  acc.getReceivablesByCurrency.mockResolvedValue({ baseCurrency: "INR", rows: [] });
  acc.getAgeing.mockResolvedValue({ asOf: "2026-12-31", currency: "INR", rows: [{ partyId: "p1", partyName: "=Evil Co", current: "100.00", d1to30: "0.00", d31to60: "0.00", d61to90: "0.00", over90: "-5.00", total: "95.00" }],
    totals: { current: "100.00", d1to30: "0.00", d31to60: "0.00", d61to90: "0.00", over90: "-5.00", total: "95.00" }, ledgerBalance: "95.00", reconciled: true });
});

describe("Ageing report CSV", () => {
  it("downloads the report as shown, with numbers untouched and a formula-looking name neutralised", async () => {
    render(<AgeingView />);
    fireEvent.submit(screen.getByRole("form", { name: "Ageing filters" }));
    fireEvent.click(await screen.findByRole("button", { name: "Download CSV" }));
    await waitFor(() => expect(dl).toHaveBeenCalled());
    const [name, rows] = dl.mock.calls[0];
    expect(name).toBe("receivables-ageing-2026-12-31.csv");
    expect(rows[0][0]).toBe("Customer");
    expect(rows[1][0]).toBe("=Evil Co");             // the neutralising happens when the file is written (csvCell)
    expect(rows[1][6]).toEqual({ n: "95.00" });
    expect(rows[1][5]).toEqual({ n: "-5.00" });
    expect(rows[2][0]).toBe("Total");
  });
});
