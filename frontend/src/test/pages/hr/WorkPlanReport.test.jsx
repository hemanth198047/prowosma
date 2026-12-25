import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getWorkPlanReport: vi.fn(), getWorkPlanSettings: vi.fn(), saveWorkPlanSettings: vi.fn(), getHrDepartments: vi.fn() }));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import WorkPlanReportSection from "../../../pages/hr/WorkPlanReportSection";

const REPORT = { from: "2027-01-04", to: "2027-01-24", requiredOfficeDays: 2, peopleShort: 1, people: [
  { employeeId: "e1", name: "Asha Rao", office: 4, remote: 3, onLocation: 0, shortOfRequired: 0, attended: 6, plannedButNoCheckIn: 1, attendedWithoutPlan: 2 },
  { employeeId: "e2", name: "Ben Lee", office: 1, remote: 5, onLocation: 0, shortOfRequired: 3, attended: 5, plannedButNoCheckIn: 0, attendedWithoutPlan: 0 }] };

describe("WorkPlanReportSection", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    api.getWorkPlanReport.mockResolvedValue(REPORT);
    api.getWorkPlanSettings.mockResolvedValue({ officeCapacity: 10, requiredOfficeDays: 2, departmentCapacity: { d1: 4 } });
    api.getHrDepartments.mockResolvedValue([{ id: "d1", name: "Engineering" }]);
  });

  it("shows who is short and the plan against check-ins", async () => {
    render(<WorkPlanReportSection admin={false} />);
    expect(await screen.findByText("Ben Lee")).toBeTruthy();
    expect(screen.getByText(/1 of 2 are short of the required office days/)).toBeTruthy();
    expect(screen.getByText(/asks for 2 office day\(s\) a week/)).toBeTruthy();
    expect(screen.getByText(/office has 10 places a day/)).toBeTruthy();
    expect(screen.queryByLabelText("Office limits")).toBeNull();
  });

  it("lets HR save the limits including a department's", async () => {
    api.saveWorkPlanSettings.mockResolvedValue({});
    render(<WorkPlanReportSection admin />);
    fireEvent.change(await screen.findByLabelText(/Office places per day/), { target: { value: "12" } });
    fireEvent.change(screen.getByLabelText(/Required office days a week/), { target: { value: "3" } });
    fireEvent.change(await screen.findByLabelText(/Places for Engineering/), { target: { value: "5" } });
    fireEvent.click(screen.getByText("Save limits"));
    await waitFor(() => expect(api.saveWorkPlanSettings).toHaveBeenCalledWith({ officeCapacity: "12", requiredOfficeDays: "3", departmentCapacity: { d1: "5" } }));
  });

  it("explains the limit of what check-ins can show", async () => {
    render(<WorkPlanReportSection admin={false} />);
    expect(await screen.findByText(/can only be compared as planned/)).toBeTruthy();
  });

  it("says when the report can't be loaded", async () => {
    api.getWorkPlanReport.mockRejectedValue(new Error("x"));
    render(<WorkPlanReportSection admin={false} />);
    expect(await screen.findByRole("alert")).toBeTruthy();
  });

  it("copes with no people", async () => {
    api.getWorkPlanReport.mockResolvedValue({ ...REPORT, people: [], peopleShort: 0 });
    render(<WorkPlanReportSection admin={false} />);
    expect(await screen.findByText("No people to show.")).toBeTruthy();
  });
});
