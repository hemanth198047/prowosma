import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({
  expMe: vi.fn(), expPolicy: vi.fn(), expClaims: vi.fn(), expAdvances: vi.fn(), expTrips: vi.fn(), expBudgets: vi.fn(), expPostClaim: vi.fn(), expUnpostClaim: vi.fn(), expSavePolicy: vi.fn(), expClaimAction: vi.fn(), expNewClaim: vi.fn(),
}));
const acc = vi.hoisted(() => ({ getAccounts: vi.fn() }));
const show = vi.hoisted(() => vi.fn());
vi.mock("../../api/ops", () => new Proxy(api, { has: () => true, get: (t, k) => (k in t ? t[k] : k === "then" ? undefined : (t[k] = vi.fn().mockResolvedValue([]))) }));
vi.mock("../../api/accounting", () => acc);
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show }) }));
vi.mock("../../components/PageHeader", () => ({ default: ({ title }) => <h1>{title}</h1> }));

import ExpensePage from "../../pages/ExpensePage";

const PAID = { id: "c1", number: "EXP-00001", employee: "m@x.com", title: "Visit", total: "349.50", status: "PAID" };

beforeEach(() => {
  vi.clearAllMocks();
  api.expMe.mockResolvedValue({ manager: true });
  api.expPolicy.mockResolvedValue({ currency: "INR", categories: [{ code: "TRAVEL", name: "Travel", accountId: "a9" }], perDiem: [], accounts: { expenseAccountId: "a1" } });
  api.expClaims.mockResolvedValue([PAID]);
  for (const k of ["expAdvances", "expTrips", "expBudgets"]) api[k].mockResolvedValue([]);
  acc.getAccounts.mockResolvedValue([{ id: "a1", code: "5300", name: "Expenses" }, { id: "a2", code: "1120", name: "Bank" }, { id: "g", code: "1000", name: "Assets", group: true }]);
});

describe("Expense posting", () => {
  it("offers Post to accounting on a paid claim, and shows where a posted one went", async () => {
    api.expPostClaim.mockResolvedValue({});
    render(<ExpensePage />);
    fireEvent.click(await screen.findByRole("button", { name: "Post to accounting" }));
    await waitFor(() => expect(api.expPostClaim).toHaveBeenCalledWith("c1"));
    api.expClaims.mockResolvedValue([{ ...PAID, entryId: "e1", entryLabel: "JV-0001" }]);
    render(<ExpensePage />);
    expect(await screen.findByText(/In the books: JV-0001/)).toBeTruthy();
  });

  it("saves the three accounts, leaving group accounts out, and keeps a category's own account when categories are saved", async () => {
    api.expSavePolicy.mockResolvedValue({});
    render(<ExpensePage />);
    fireEvent.click(await screen.findByRole("tab", { name: "Policy" }));
    const form = await screen.findByRole("form", { name: "Accounting accounts" });
    expect([...form.querySelectorAll("option")].some((o) => o.textContent.includes("Assets"))).toBe(false);
    const [expense, payment] = form.querySelectorAll("select");
    fireEvent.change(payment, { target: { value: "a2" } });
    fireEvent.submit(form);
    await waitFor(() => expect(api.expSavePolicy).toHaveBeenCalledWith({ accounts: { expenseAccountId: "a1", paymentAccountId: "a2", advanceAccountId: "" } }));
    expect(expense.value).toBe("a1");
    fireEvent.click(screen.getByRole("button", { name: "Save categories" }));
    await waitFor(() => expect(api.expSavePolicy).toHaveBeenCalledWith({ categories: [expect.objectContaining({ code: "TRAVEL", accountId: "a9" })] }));
  });

  it("lets a manager take a posted claim out of the books with a reason, and set the account of one category", async () => {
    api.expUnpostClaim.mockResolvedValue({}); api.expSavePolicy.mockResolvedValue({});
    api.expClaims.mockResolvedValue([{ ...PAID, entryId: "e1", entryLabel: "JV-0001" }]);
    vi.spyOn(window, "prompt").mockReturnValue("Wrong category");
    render(<ExpensePage />);
    fireEvent.click(await screen.findByRole("button", { name: "Take out of the books" }));
    await waitFor(() => expect(api.expUnpostClaim).toHaveBeenCalledWith("c1", "Wrong category"));
    fireEvent.click(await screen.findByRole("tab", { name: "Policy" }));
    fireEvent.change(await screen.findByLabelText("Account for Travel"), { target: { value: "a2" } });
    fireEvent.click(screen.getByRole("button", { name: "Save category accounts" }));
    await waitFor(() => expect(api.expSavePolicy).toHaveBeenCalledWith({ categories: [expect.objectContaining({ code: "TRAVEL", accountId: "a2" })] }));
  });
});
