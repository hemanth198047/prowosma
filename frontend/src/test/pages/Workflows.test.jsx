// SIMULATED: the API is mocked. These tests check what the Business workflows page shows and sends; the rules are covered by FlowLinksApiTest on the backend.
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";

vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
vi.mock("../../components/PageHeader", () => ({ default: ({ title }) => <h1>{title}</h1> }));
const api = vi.hoisted(() => Object.fromEntries(["flMe", "flDefs", "flLimits", "flList", "flStart", "flGet", "flStep", "flCancel", "flBridges", "flRecords", "flSetRefs", "flChecks", "flSync"].map((k) => [k, vi.fn()])));
vi.mock("../../api/ops", () => api);

import WorkflowsPage from "../../pages/WorkflowsPage";

const proc = { id: "p1", type: "HIRE_TO_RETIRE", anchor: "Engineer", status: "ACTIVE", owner: "a@a.com", links: [], stages: [{ name: "Hiring request", state: "PENDING", page: "" }, { name: "Training", state: "PENDING", page: "" }] };

beforeEach(() => {
  Object.values(api).forEach((f) => f.mockReset());
  api.flMe.mockResolvedValue({ manager: true });
  api.flDefs.mockResolvedValue([{ type: "HIRE_TO_RETIRE", steps: [] }]);
  api.flList.mockResolvedValue([{ id: "p1", type: "HIRE_TO_RETIRE", anchor: "Engineer", status: "ACTIVE", progress: "0/2" }]);
  api.flGet.mockResolvedValue(proc);
  api.flRecords.mockResolvedValue([{ id: "rq1", label: "Engineer (approved)" }]);
  api.flChecks.mockResolvedValue({ refs: {}, checks: [{ index: 0, name: "Hiring request", stepState: "PENDING", result: "NEEDS_REF", detail: "Link the requisition to check this step." }] });
});
const open = async () => { render(<MemoryRouter><WorkflowsPage /></MemoryRouter>); fireEvent.click(await screen.findByRole("button", { name: "Open" })); await screen.findByText("Linked records"); };

describe("Business workflows: linked records", () => {
  it("shows what each module says and saves the linked records", async () => {
    api.flSetRefs.mockResolvedValue(proc);
    await open();
    expect(await screen.findByText("Needs a linked record")).toBeInTheDocument();
    await screen.findAllByRole("option", { name: "Engineer (approved)" });
    fireEvent.change(screen.getByLabelText("Requisition"), { target: { value: "rq1" } });
    fireEvent.click(screen.getByRole("button", { name: "Save links" }));
    await waitFor(() => expect(api.flSetRefs).toHaveBeenCalledWith("p1", expect.objectContaining({ requisitionId: "rq1" })));
  });
  it("ticks what the modules prove and updates the process", async () => {
    api.flSync.mockResolvedValue({ ticked: ["Hiring request"], process: { ...proc, stages: [{ ...proc.stages[0], state: "DONE", evidence: "Requisition approved" }, proc.stages[1]] } });
    await open();
    fireEvent.click(screen.getByRole("button", { name: "Tick what the modules prove" }));
    await waitFor(() => expect(api.flSync).toHaveBeenCalledWith("p1"));
    expect(await screen.findByText("Requisition approved")).toBeInTheDocument();
  });
  it("offers a manager a way to tick a step without its record, with a reason", async () => {
    window.prompt = vi.fn(() => "Handled outside");
    api.flStep.mockResolvedValue(proc);
    await open();
    fireEvent.click(await screen.findByRole("button", { name: "Done without the record" }));
    await waitFor(() => expect(api.flStep).toHaveBeenCalledWith("p1", 0, { override: true, note: "Handled outside" }));
  });
  it("does not offer that to someone who isn't a manager", async () => {
    api.flMe.mockResolvedValue({ manager: false });
    await open();
    expect(screen.queryByRole("button", { name: "Done without the record" })).toBeNull();
  });
  it("offers a purchase order picker for a procure-to-pay process and an expense claim picker for expenses (the page asks for both kinds)", async () => {
    api.flGet.mockResolvedValue({ ...proc, type: "PROCURE_TO_PAY" });
    api.flRecords.mockResolvedValue([{ id: "po1", label: "PO-1 (approved)" }]);
    api.flSetRefs.mockResolvedValue(proc);
    await open();
    await screen.findAllByRole("option", { name: "PO-1 (approved)" });
    fireEvent.change(screen.getByLabelText("Purchase order"), { target: { value: "po1" } });
    fireEvent.click(screen.getByRole("button", { name: "Save links" }));
    await waitFor(() => expect(api.flSetRefs).toHaveBeenCalledWith("p1", expect.objectContaining({ purchaseOrderId: "po1" })));
    expect(api.flRecords).toHaveBeenCalledWith("purchase_order");
    expect(api.flRecords).toHaveBeenCalledWith("expense_claim");
    expect(api.flRecords).toHaveBeenCalledWith("sales_order");
  });
  it("marks steps the background catch-up ticked and shows when it could not finish", async () => {
    api.flSync.mockResolvedValue({ ticked: ["Hiring request"], process: { ...proc, autoSyncError: "Something was unreachable", stages: [{ ...proc.stages[0], state: "DONE", by: "a@a.com", auto: true, evidence: "Requisition approved" }, proc.stages[1]] } });
    await open();
    fireEvent.click(screen.getByRole("button", { name: "Tick what the modules prove" }));
    expect(await screen.findByText("a@a.com (automatic)")).toBeInTheDocument();
    expect(screen.getByRole("alert")).toHaveTextContent("Something was unreachable");
  });
});
