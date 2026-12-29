import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getRequisitions: vi.fn(), getRfqs: vi.fn(), createRequisition: vi.fn(), requisitionAction: vi.fn(), createRfq: vi.fn(), getRfqComparison: vi.fn(), awardRfq: vi.fn(), recordRfqQuote: vi.fn() }));
vi.mock("../../api/ops", () => api);
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import SourcingPanel from "../../pages/SourcingPanel";

const props = { me: { manager: true }, items: [{ id: "i1", sku: "P", name: "Part", kind: "GOODS" }], suppliers: [{ id: "s1", name: "Acme", status: "APPROVED" }, { id: "s2", name: "Bolt", status: "APPROVED" }], warehouses: [{ id: "w1", name: "Main", active: true }] };

beforeEach(() => {
  vi.clearAllMocks();
  api.getRequisitions.mockResolvedValue([{ id: "r1", number: "REQ-00001", title: "Parts", neededBy: "2099-03-10", estimatedTotal: "500.00", status: "PENDING", budgetCheck: { status: "OVER", remaining: "100" } }]);
  api.getRfqs.mockResolvedValue([{ id: "q1", number: "RFQ-00001", title: "Parts", supplierIds: ["s1", "s2"], status: "OPEN", lines: [{ itemId: "i1" }] }]);
  api.requisitionAction.mockResolvedValue({}); api.awardRfq.mockResolvedValue({});
  api.getRfqComparison.mockResolvedValue({ rfqId: "q1", number: "RFQ-00001", status: "OPEN", note: "Only quotes that cover every line", quotes: [{ supplierId: "s1", complete: true, total: "600.00", currency: "INR", validUntil: "2099-01-01", lowest: false }, { supplierId: "s2", complete: true, total: "480.00", currency: "INR", validUntil: "2099-01-01", lowest: true }] });
});

describe("SourcingPanel", () => {
  it("asks for a reason before approving an over-budget requisition", async () => {
    vi.spyOn(window, "prompt").mockReturnValue("Customer order");
    render(<SourcingPanel {...props} />);
    fireEvent.click(await screen.findByRole("button", { name: "Approve" }));
    await waitFor(() => expect(api.requisitionAction).toHaveBeenCalledWith("r1", "approve", { note: "Customer order" }));
  });
  it("compares quotes, marks the lowest and awards one", async () => {
    render(<SourcingPanel {...props} />);
    fireEvent.click(await screen.findByRole("button", { name: "Compare" }));
    expect(await screen.findByText(/Bolt \(lowest\)/)).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Deliver to"), { target: { value: "w1" } });
    fireEvent.click(screen.getAllByRole("button", { name: "Award" })[1]);
    await waitFor(() => expect(api.awardRfq).toHaveBeenCalledWith("q1", { supplierId: "s2", warehouseId: "w1" }));
  });
});
