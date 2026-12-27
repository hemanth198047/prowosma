import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const ops = vi.hoisted(() => ({ invPostMonth: vi.fn(), invPostingAccounts: vi.fn(), invPostingHistory: vi.fn(), invSavePostingAccounts: vi.fn(), invStockAccounts: vi.fn(), invSaveStockAccounts: vi.fn(), invReverseMonth: vi.fn(), getInvWarehouses: vi.fn() }));
const acc = vi.hoisted(() => ({ getAccounts: vi.fn() }));
vi.mock("../../api/ops", () => ops);
vi.mock("../../api/accounting", () => acc);
import StockPosting from "../../components/StockPosting";

beforeEach(() => {
  vi.clearAllMocks();
  ops.invPostingAccounts.mockResolvedValue({ stockAccountId: "a1" });
  ops.invPostingHistory.mockResolvedValue([]);
  ops.invStockAccounts.mockResolvedValue({ byCategory: {}, byWarehouse: {} }); ops.getInvWarehouses.mockResolvedValue([{ id: "w1", name: "Bonded" }]);
  acc.getAccounts.mockResolvedValue([{ id: "a1", code: "1400", name: "Stock", rootType: "ASSET" }, { id: "e1", code: "5100", name: "COGS", rootType: "EXPENSE" }, { id: "l1", code: "2300", name: "Accrued", rootType: "LIABILITY" }]);
});

describe("Stock posting", () => {
  it("offers only accounts of the right type for each role", async () => {
    render(<StockPosting />);
    const form = await screen.findByRole("form", { hidden: true, name: "Stock posting accounts" });
    const [stock, clearing, cogs] = form.querySelectorAll("select");
    expect([...stock.options].map((o) => o.textContent)).toEqual(["Not chosen", "1400 Stock"]);
    expect([...clearing.options].map((o) => o.textContent)).toEqual(["Not chosen", "2300 Accrued"]);
    expect(form.querySelectorAll("select").length).toBe(6);
    expect([...cogs.options].map((o) => o.textContent)).toEqual(["Not chosen", "5100 COGS"]);
  });
  it("posts a month and shows what went in; shows the refusal otherwise", async () => {
    ops.invPostMonth.mockResolvedValueOnce({ month: "2025-03", alreadyPosted: false, received: "123.46", issued: "49.38", countGain: "20.00", countLoss: "12.35" });
    render(<StockPosting />);
    const form = await screen.findByRole("form", { hidden: true, name: "Post stock month" });
    fireEvent.submit(form);
    expect(await screen.findByText(/2025-03 posted: received 123.46, issued 49.38/)).toBeTruthy();
    ops.invPostMonth.mockRejectedValueOnce({ response: { data: { message: "Choose the stock accounts first." } } });
    fireEvent.submit(form);
    expect(await screen.findByText("Choose the stock accounts first.")).toBeTruthy();
  });
  it("says so when accounting can't be reached", async () => {
    acc.getAccounts.mockRejectedValue({ response: { status: 403 } });
    render(<StockPosting />);
    expect(await screen.findByRole("alert")).toBeTruthy();
  });
  it("adds an own stock account for a category and reverses a posted month with a reason", async () => {
    ops.invSaveStockAccounts.mockResolvedValue({ byCategory: { "Raw materials": "a1" }, byWarehouse: {} });
    ops.invPostingHistory.mockResolvedValue([{ id: "h1", month: "2025-03", received: "10", issued: "0", entryLabel: "JE-1" }]);
    ops.invReverseMonth.mockResolvedValue({ reversed: true });
    render(<StockPosting />);
    const own = await screen.findByRole("form", { hidden: true, name: "Own stock accounts" });
    fireEvent.change(screen.getByLabelText("Category name", { hidden: true }), { target: { value: "Raw materials" } });
    const sel = own.querySelectorAll("select"); fireEvent.change(sel[sel.length - 1], { target: { value: "a1" } });
    fireEvent.click(screen.getByRole("button", { hidden: true, name: "Add stock account" }));
    await waitFor(() => expect(ops.invSaveStockAccounts).toHaveBeenCalledWith({ byCategory: { "Raw materials": "a1" }, byWarehouse: {} }));
    fireEvent.click(await screen.findByRole("button", { hidden: true, name: "Reverse 2025-03" }));
    fireEvent.change(screen.getByLabelText("Why", { hidden: true }), { target: { value: "Wrong costs" } });
    fireEvent.click(screen.getAllByRole("button", { hidden: true, name: "Reverse 2025-03" }).pop());
    await waitFor(() => expect(ops.invReverseMonth).toHaveBeenCalledWith({ month: "2025-03", reason: "Wrong costs", date: undefined }));
    expect(await screen.findByText(/2025-03 reversed/, { selector: "p" }, { hidden: true }).catch(() => screen.findByText(/2025-03 reversed/))).toBeTruthy();
  });
});
