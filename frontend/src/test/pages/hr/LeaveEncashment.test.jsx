import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getLeaveTypes: vi.fn(), getEncashments: vi.fn(), submitEncashment: vi.fn(), cancelEncashment: vi.fn(), approveEncashment: vi.fn(), rejectEncashment: vi.fn(), reverseEncashment: vi.fn(), getLeaveCalendar: vi.fn() }));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import LeaveEncashmentSection from "../../../pages/hr/LeaveEncashmentSection";
import LeaveCalendarSection from "../../../pages/hr/LeaveCalendarSection";

const X = (o) => ({ id: "x1", employeeId: "e1", employeeName: "Asha", typeId: "t1", type: "Annual", days: "4.5", status: "SUBMITTED", ...o });

describe("LeaveEncashmentSection", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    api.getLeaveTypes.mockResolvedValue([{ id: "t1", name: "Annual", active: true, encashMax: "10" }, { id: "t2", name: "Sick", active: true, encashMax: "0" }]);
    api.getEncashments.mockResolvedValue([]);
  });

  it("offers only types that can be paid out and sends the request", async () => {
    api.submitEncashment.mockResolvedValue({});
    render(<LeaveEncashmentSection employee="e1" admin={false} />);
    const select = await screen.findByLabelText("Leave type");
    expect(screen.queryByText(/Sick/)).toBeNull();
    fireEvent.change(select, { target: { value: "t1" } });
    fireEvent.change(screen.getByLabelText("Days to be paid"), { target: { value: "3" } });
    fireEvent.click(screen.getByText("Ask for pay-out"));
    await waitFor(() => expect(api.submitEncashment).toHaveBeenCalledWith({ typeId: "t1", days: "3" }));
  });

  it("shows the server's reason when the request is refused", async () => {
    api.submitEncashment.mockRejectedValue({ response: { data: { message: "At most 10 days of Annual can be paid out per year." } } });
    render(<LeaveEncashmentSection employee="e1" admin={false} />);
    fireEvent.change(await screen.findByLabelText("Leave type"), { target: { value: "t1" } });
    fireEvent.change(screen.getByLabelText("Days to be paid"), { target: { value: "30" } });
    fireEvent.click(screen.getByText("Ask for pay-out"));
    expect(await screen.findByRole("alert")).toBeTruthy();
    expect(screen.getByText(/At most 10 days/)).toBeTruthy();
  });

  it("lets a person withdraw a waiting request and shows the pay month of an approved one", async () => {
    api.getEncashments.mockResolvedValue([X(), X({ id: "x2", status: "APPROVED", targetMonth: "2027-01", amount: "4500.00" })]);
    api.cancelEncashment.mockResolvedValue({});
    render(<LeaveEncashmentSection employee="e1" admin={false} />);
    expect(await screen.findByText(/in 2027-01 payroll, 4500.00/)).toBeTruthy();
    fireEvent.click(screen.getByText("Withdraw"));
    await waitFor(() => expect(api.cancelEncashment).toHaveBeenCalledWith("x1"));
  });

  it("HR approves into the chosen month and declines with a reason", async () => {
    api.getEncashments.mockImplementation((scope) => Promise.resolve(scope === "all" ? [X()] : []));
    api.approveEncashment.mockResolvedValue({}); api.rejectEncashment.mockResolvedValue({});
    render(<LeaveEncashmentSection employee={null} admin />);
    fireEvent.change(await screen.findByLabelText("Pay month for x1"), { target: { value: "2027-02" } });
    fireEvent.click(screen.getByText("Approve"));
    await waitFor(() => expect(api.approveEncashment).toHaveBeenCalledWith("x1", "2027-02"));
    fireEvent.change(screen.getByLabelText("Reason for x1"), { target: { value: "Not now" } });
    fireEvent.click(screen.getByText("Decline"));
    await waitFor(() => expect(api.rejectEncashment).toHaveBeenCalledWith("x1", "Not now"));
  });

  it("HR can reverse an approved pay-out", async () => {
    api.getEncashments.mockImplementation((scope) => Promise.resolve(scope === "all" ? [X({ status: "APPROVED", targetMonth: "2027-01", amount: "4500.00" })] : []));
    api.reverseEncashment.mockResolvedValue({});
    render(<LeaveEncashmentSection employee={null} admin />);
    fireEvent.click(await screen.findByLabelText("Reverse x1"));
    await waitFor(() => expect(api.reverseEncashment).toHaveBeenCalledWith("x1"));
  });

  it("is hidden when payroll is off or nothing applies", async () => {
    api.getLeaveTypes.mockRejectedValue(new Error("x"));
    const { container } = render(<LeaveEncashmentSection employee="e1" admin={false} />);
    await waitFor(() => expect(api.getLeaveTypes).toHaveBeenCalled());
    expect(container.textContent).toBe("");
  });
});

describe("LeaveCalendarSection", () => {
  it("lists holidays and who is away, marking leave not yet approved", async () => {
    api.getLeaveCalendar.mockResolvedValue({ holidays: [{ date: "2027-01-26", name: "Republic Day" }], away: [{ employee: "Asha", type: "Annual", fromDate: "2027-01-04", toDate: "2027-01-06", status: "PENDING" }] });
    render(<LeaveCalendarSection />);
    expect(await screen.findByText(/Republic Day/)).toBeTruthy();
    expect(screen.getByText("2027-01-04 to 2027-01-06")).toBeTruthy();
    expect(screen.getByText("Not yet approved")).toBeTruthy();
  });

  it("says when nobody is away", async () => {
    api.getLeaveCalendar.mockResolvedValue({ holidays: [], away: [] });
    render(<LeaveCalendarSection />);
    expect(await screen.findByText(/Nobody is away/)).toBeTruthy();
  });

  it("says when it can't load", async () => {
    api.getLeaveCalendar.mockRejectedValue(new Error("x"));
    render(<LeaveCalendarSection />);
    expect(await screen.findByRole("alert")).toBeTruthy();
  });
});
