import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import LeaveOverridesSection from "../../../pages/hr/LeaveOverridesSection";
import { saveLeaveType, getHrDepartments } from "../../../api/hr";

vi.mock("../../../api/hr", () => ({ getHrDepartments: vi.fn(), saveLeaveType: vi.fn() }));
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));

const types = [{ id: "t1", name: "Annual", overrides: [{ scope: "COUNTRY", value: "India", daysPerYear: 24, carryOverMax: null, encashMax: null, encashKeep: null }, { scope: "DEPARTMENT", value: "d1", daysPerYear: 28, carryOverMax: 5, encashMax: null, encashKeep: null }] }, { id: "t2", name: "Sick", overrides: [] }];

beforeEach(() => { vi.clearAllMocks(); getHrDepartments.mockResolvedValue([{ id: "d1", name: "Sales" }]); saveLeaveType.mockResolvedValue({}); });

describe("Leave rules by group", () => {
  it("shows nothing until a type is chosen, then its rules with department names", async () => {
    render(<LeaveOverridesSection types={types} />);
    expect(screen.queryByRole("table")).toBeNull();
    fireEvent.change(screen.getByLabelText("Leave type"), { target: { value: "t1" } });
    expect(await screen.findByText("Country: India")).toBeInTheDocument();
    expect(screen.getByText("Department: Sales")).toBeInTheDocument();
    expect(screen.getAllByText("same as type").length).toBeGreaterThan(0);
  });
  it("says everyone follows the type when there are no rules", async () => {
    render(<LeaveOverridesSection types={types} />);
    fireEvent.change(screen.getByLabelText("Leave type"), { target: { value: "t2" } });
    expect(screen.getByText(/everyone follows the type/)).toBeInTheDocument();
  });
  it("adds a rule to the existing list and sends only what was filled in", async () => {
    const onSaved = vi.fn();
    render(<LeaveOverridesSection types={types} onSaved={onSaved} />);
    fireEvent.change(screen.getByLabelText("Leave type"), { target: { value: "t2" } });
    fireEvent.change(screen.getByLabelText("Country"), { target: { value: "Germany" } });
    fireEvent.change(screen.getByLabelText("Days per year"), { target: { value: "30" } });
    fireEvent.click(screen.getByRole("button", { name: "Save rule" }));
    await waitFor(() => expect(saveLeaveType).toHaveBeenCalledWith("t2", { overrides: [{ scope: "COUNTRY", value: "Germany", daysPerYear: "30", carryOverMax: "", encashMax: "", encashKeep: "" }] }));
    expect(onSaved).toHaveBeenCalled();
  });
  it("removes one rule and keeps the other", async () => {
    render(<LeaveOverridesSection types={types} />);
    fireEvent.change(screen.getByLabelText("Leave type"), { target: { value: "t1" } });
    fireEvent.click(await screen.findByRole("button", { name: "Remove rule for India" }));
    await waitFor(() => expect(saveLeaveType).toHaveBeenCalled());
    const sent = saveLeaveType.mock.calls[0][1].overrides;
    expect(sent).toHaveLength(1);
    expect(sent[0]).toMatchObject({ scope: "DEPARTMENT", value: "d1", daysPerYear: "28", carryOverMax: "5", encashMax: "" });
  });
  it("uses a department list for the department scope and keeps the form open when the save is refused", async () => {
    saveLeaveType.mockRejectedValueOnce({ response: { data: { message: "No." } } });
    render(<LeaveOverridesSection types={types} />);
    fireEvent.change(screen.getByLabelText("Leave type"), { target: { value: "t2" } });
    fireEvent.change(screen.getByLabelText("Applies to"), { target: { value: "DEPARTMENT" } });
    fireEvent.change(await screen.findByLabelText("Department"), { target: { value: "d1" } });
    fireEvent.change(screen.getByLabelText("Days per year"), { target: { value: "9" } });
    fireEvent.click(screen.getByRole("button", { name: "Save rule" }));
    await waitFor(() => expect(saveLeaveType).toHaveBeenCalled());
    expect(screen.getByLabelText("Days per year")).toHaveValue("9");
  });
});
