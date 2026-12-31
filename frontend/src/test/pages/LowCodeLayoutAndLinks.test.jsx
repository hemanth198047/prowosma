import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent, within } from "@testing-library/react";
import { useState, useEffect } from "react";

const api = vi.hoisted(() => ({
  lcMe: vi.fn(), lcApps: vi.fn(), lcNotifications: vi.fn(), lcApp: vi.fn(), lcDefinition: vi.fn(), lcRecords: vi.fn(), lcDashboard: vi.fn(), lcAddRecord: vi.fn(), lcEditRecord: vi.fn(),
  lcSaveDraft: vi.fn(), lcPreviewFormula: vi.fn(), lcTry: vi.fn(), lcCreate: vi.fn(), lcImport: vi.fn(), lcExport: vi.fn(), lcVersions: vi.fn(), lcPublish: vi.fn(), lcVersionAct: vi.fn(), lcApproval: vi.fn(), lcDelRecord: vi.fn(),
}));
vi.mock("../../api/ops", () => api);
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
vi.mock("../../components/PageHeader", () => ({ default: ({ title }) => <h1>{title}</h1> }));
vi.mock("../../components/OpsKit", () => ({
  Gate: ({ state, children }) => (state?.data ? children(state.data) : <p>loading</p>),
  Form: () => null,
  Kv: () => null,
  Table: ({ rows, actions }) => <div>{(rows || []).map((r, i) => <div key={r.id || i}>{r.name}{actions ? actions(r) : null}</div>)}</div>,
  Tabs: ({ tabs, value, onChange }) => <div>{tabs.map(([k, l]) => <button key={k} type="button" aria-pressed={value === k} onClick={() => onChange(k)}>{l}</button>)}</div>,
  usePage: (fn, deps = []) => { const [data, setData] = useState(null); const [error, setError] = useState(null); const reload = () => Promise.resolve(fn()).then(setData).catch(setError); useEffect(() => { reload(); }, deps); // eslint-disable-line
    return [{ data, error }, reload]; },
  useRun: () => [async (f) => f(), false],
}));
import LowCodePage from "../../pages/LowCodePage";

const def = {
  objects: [
    { key: "customer", label: "Customer", fields: [{ key: "name", label: "Name", type: "TEXT" }] },
    { key: "order", label: "Order", fields: [{ key: "ref", label: "Reference", type: "TEXT" }, { key: "customer", label: "Customer", type: "LOOKUP", lookup: "customer" }, { key: "note", label: "Note", type: "TEXT" }, { key: "limit", label: "Limit", type: "FORMULA", formula: "{customer.creditLimit}" }],
      layout: { sections: [{ title: "Who", columns: 2, fields: ["customer", "ref"] }] } }],
  dashboards: [],
};

beforeEach(() => {
  vi.clearAllMocks();
  api.lcMe.mockResolvedValue({ manager: true }); api.lcApps.mockResolvedValue([{ id: "a1", name: "Sales", liveVersion: 1 }]); api.lcNotifications.mockResolvedValue([]);
  api.lcApp.mockResolvedValue({ id: "a1", name: "Sales", liveVersion: 1, draft: def });
  api.lcDefinition.mockResolvedValue({ env: "LIVE", definition: def });
  api.lcRecords.mockImplementation((id, object) => Promise.resolve(object === "customer" ? [{ id: "c1", data: { name: "Acme" } }, { id: "c2", data: { name: "Beta" } }] : []));
  api.lcDashboard.mockResolvedValue([]);
});

const openApp = async () => { render(<LowCodePage />); const open = (await screen.findAllByRole("button")).find((b) => /open|use/i.test(b.textContent)); fireEvent.click(open); };

describe("low-code form layout and links", () => {
  it("shows the form in the sections the builder chose, with leftover fields after them, and a pick-list for links", async () => {
    await openApp();
    fireEvent.change(await screen.findByLabelText("Table"), { target: { value: "order" } });
    const who = await screen.findByRole("group", { name: "Who" });
    expect(within(who).getByText(/Reference/)).toBeInTheDocument();
    expect(within(who).queryByText(/Note/)).toBeNull();
    expect(screen.getByText(/Note/)).toBeInTheDocument(); // not in a section, so shown after them
    expect(screen.queryByLabelText(/Limit/)).toBeNull();  // formulas are not typed in
    const pick = await screen.findByRole("combobox", { name: "Customer" });
    expect(within(pick).getByRole("option", { name: "Acme" })).toBeInTheDocument();
    fireEvent.change(pick, { target: { value: "c2" } });
    fireEvent.change(screen.getByLabelText(/Reference/), { target: { value: "O-9" } });
    api.lcAddRecord.mockResolvedValue({ id: "r1" });
    fireEvent.click(screen.getByRole("button", { name: "Add" }));
    await waitFor(() => expect(api.lcAddRecord).toHaveBeenCalled());
    expect(api.lcAddRecord.mock.calls[0][1]).toBe("order");
    expect(api.lcAddRecord.mock.calls[0][3]).toMatchObject({ customer: "c2", ref: "O-9" });
  });

  it("falls back to typing an id when the person may not list the linked records", async () => {
    api.lcRecords.mockImplementation((id, object) => (object === "customer" ? Promise.reject(new Error("403")) : Promise.resolve([])));
    await openApp();
    fireEvent.change(await screen.findByLabelText("Table"), { target: { value: "order" } });
    expect(await screen.findByPlaceholderText("id of a customer record")).toBeInTheDocument();
  });

  it("lets a manager arrange the form by drag and drop and save it in the draft, and try a formula against a record", async () => {
    await openApp();
    fireEvent.click(await screen.findByRole("button", { name: "Build" }));
    const designer = await screen.findByLabelText("Form layout designer");
    fireEvent.change(within(designer).getByLabelText("Object"), { target: { value: "order" } });
    const note = within(designer).getByText("Note").closest("li");
    const who = within(designer).getByRole("region", { name: /Section Who/ });
    const data = new Map();
    const dataTransfer = { setData: (k, v) => data.set(k, v), getData: (k) => data.get(k) };
    fireEvent.dragStart(note, { dataTransfer });
    fireEvent.drop(who, { dataTransfer });
    fireEvent.click(screen.getByRole("button", { name: "Save draft" }));
    await waitFor(() => expect(api.lcSaveDraft).toHaveBeenCalled());
    const saved = api.lcSaveDraft.mock.calls[0][1].objects.find((o) => o.key === "order");
    expect(saved.layout.sections[0]).toMatchObject({ title: "Who", columns: 2 });
    expect(saved.layout.sections[0].fields).toEqual(["customer", "ref", "note"]);
    // the keyboard route does the same thing
    fireEvent.click(within(designer).getByRole("button", { name: "Move Note up" }));
    api.lcPreviewFormula.mockResolvedValue({ ok: true, result: "2010", reads: 2 });
    fireEvent.change(screen.getByLabelText("Object to try it on"), { target: { value: "order" } });
    fireEvent.change(screen.getByLabelText("Formula to try with other objects"), { target: { value: "{customer.creditLimit} * 2" } });
    fireEvent.click(screen.getByRole("button", { name: "Work it out" }));
    expect(await screen.findByText(/Result: 2010 \(2 reads\)/)).toBeInTheDocument();
    expect(api.lcPreviewFormula).toHaveBeenCalledWith("a1", { object: "order", recordId: "", expr: "{customer.creditLimit} * 2" });
    api.lcPreviewFormula.mockRejectedValue({ response: { status: 400, data: { code: "INVALID_EXPRESSION", message: "customer has no field 'x'." } } });
    fireEvent.click(screen.getByRole("button", { name: "Work it out" }));
    expect(await screen.findByText(/Problem:/)).toBeInTheDocument();
  });
});
