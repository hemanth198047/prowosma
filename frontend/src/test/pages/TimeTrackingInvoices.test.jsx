import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import TimeTracking from "../../pages/TimeTracking";

const tt = vi.hoisted(() => ({ getTimeReport: vi.fn(), getInvoices: vi.fn(), generateInvoice: vi.fn(), updateInvoice: vi.fn(), deleteInvoice: vi.fn(), createInvoice: vi.fn() }));
vi.mock("../../api/timeTracking", () => tt);
vi.mock("../../api/projects", () => ({ getProjects: vi.fn().mockResolvedValue({ data: [{ id: "p1", name: "Alpha" }] }) }));
const toast = vi.hoisted(() => vi.fn());
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: toast }) }));
vi.mock("../../hooks/useConfirm", () => ({ useConfirm: () => vi.fn().mockResolvedValue(true) }));

const report = { entries: [], totalMinutes: 0, totalHours: 0, billableMinutes: 0, billableHours: 0, totalAmount: 0, projectBreakdown: [], memberBreakdown: [] };
beforeEach(() => {
  vi.clearAllMocks();
  tt.getTimeReport.mockResolvedValue({ data: report });
  tt.getInvoices.mockResolvedValue({ data: { data: [{ id: "i1", invoiceNumber: "INV-0001", status: "DRAFT", projectName: "Alpha", clientName: "Acme", lineItems: [], subtotal: 100, taxAmount: 0, total: 100, currency: "INR", taxRate: 0 }] } });
});

describe("Invoices on the time page", () => {
  it("sends no fallback rate unless one is typed, passes currency and dates, and shows the server's reason when refused", async () => {
    tt.generateInvoice.mockRejectedValue({ response: { status: 422, data: { message: "60 billable minutes have no rate." } } });
    render(<TimeTracking />);
    fireEvent.click((await screen.findAllByText("Generate Invoice"))[0]);
    fireEvent.change(await screen.findByLabelText("Currency (three letters)"), { target: { value: "inr" } });
    fireEvent.change(screen.getByLabelText("Only time logged from (optional)"), { target: { value: "2027-01-01" } });
    fireEvent.click(screen.getAllByText("Generate Invoice").pop());
    await waitFor(() => expect(tt.generateInvoice).toHaveBeenCalled());
    const sent = tt.generateInvoice.mock.calls[0][0];
    expect(sent.hourlyRate).toBeUndefined();
    expect(sent.currency).toBe("INR");
    expect(sent.from).toBe("2027-01-01T00:00:00");
    await waitFor(() => expect(toast).toHaveBeenCalledWith(expect.stringContaining("no rate"), "error"));
  });

  it("offers a draft only the step the server allows and reports a refused change", async () => {
    tt.updateInvoice.mockRejectedValue({ response: { status: 409, data: { message: "An invoice can't go from draft to paid." } } });
    render(<TimeTracking />);
    fireEvent.click(await screen.findByText("Invoices"));
    fireEvent.click(await screen.findByText("INV-0001"));
    expect(await screen.findByText("SENT")).toBeTruthy();
    expect(screen.queryByText("PAID")).toBeNull();
    fireEvent.click(screen.getByText("SENT"));
    await waitFor(() => expect(toast).toHaveBeenCalledWith(expect.stringContaining("can't go from"), "error"));
  });

  it("hides invoices from someone who is refused them", async () => {
    tt.getInvoices.mockRejectedValue({ response: { status: 403, data: {} } });
    render(<TimeTracking />);
    await screen.findByText("Time Report");
    await waitFor(() => expect(screen.queryByText("Invoices")).toBeNull());
    expect(screen.queryByText("Generate Invoice")).toBeNull();
  });
});
