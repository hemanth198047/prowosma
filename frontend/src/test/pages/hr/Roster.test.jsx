import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getShiftRotations: vi.fn(), getShifts: vi.fn(), saveShiftRotation: vi.fn(), getUnpaidDays: vi.fn(), confirmUnpaidDays: vi.fn() }));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import RotationsSection from "../../../pages/hr/RotationsSection";
import UnpaidDaysSection from "../../../pages/hr/UnpaidDaysSection";

beforeEach(() => { vi.clearAllMocks(); });

describe("Rotations", () => {
  it("builds a rotation from at least two steps and saves it with a numeric step length", async () => {
    api.getShiftRotations.mockResolvedValue([{ id: "r1", name: "Old", steps: ["Early", "Late"], stepDays: 7, anchorDate: "2026-03-02", active: true }]);
    api.getShifts.mockResolvedValue([{ id: "s1", name: "Early", active: true }, { id: "s2", name: "Late", active: true }, { id: "s3", name: "Gone", active: false }]);
    api.saveShiftRotation.mockResolvedValue({});
    render(<RotationsSection />);
    expect(await screen.findByText(/Old: Early then Late, 7 days each, from 2026-03-02/)).toBeTruthy();
    const save = screen.getByRole("button", { name: "Save rotation" });
    expect(save.disabled).toBe(true);
    expect([...screen.getByLabelText("Add a step").querySelectorAll("option")].map((o) => o.textContent)).toEqual(["Choose a shift…", "Early", "Late"]);
    fireEvent.change(screen.getByLabelText("Name"), { target: { value: "Weekly" } });
    fireEvent.change(screen.getByLabelText("Pattern starts on"), { target: { value: "2026-04-06" } });
    for (const id of ["s1", "s2"]) { fireEvent.change(screen.getByLabelText("Add a step"), { target: { value: id } }); fireEvent.click(screen.getByRole("button", { name: "Add step" })); }
    expect(screen.getByText(/Early then Late/, { selector: "p" })).toBeTruthy();
    expect(save.disabled).toBe(false);
    fireEvent.click(save);
    await waitFor(() => expect(api.saveShiftRotation).toHaveBeenCalledWith(null, { name: "Weekly", anchorDate: "2026-04-06", stepDays: 7, shiftIds: ["s1", "s2"] }));
  });
  it("says so when the rotations can't be loaded", async () => {
    api.getShiftRotations.mockRejectedValue(new Error("x")); api.getShifts.mockResolvedValue([]);
    render(<RotationsSection />);
    expect(await screen.findByText(/Couldn't load the rotations/)).toBeTruthy();
  });
});

describe("Unpaid days from attendance", () => {
  const ROW = { employeeId: "e1", name: "Sam Lee", absentDays: 2, shortDays: 1, halfDays: 1, suggestedDays: "3.5", confirmedDays: null, reason: null };
  it("warns when attendance changed after HR confirmed", async () => {
    api.getUnpaidDays.mockResolvedValue({ month: "2026-03", locked: false, rows: [{ ...ROW, confirmedDays: "5", reason: "x", changedSinceConfirmed: true }] });
    render(<UnpaidDaysSection />);
    expect(await screen.findByText(/Attendance changed since you confirmed/)).toBeTruthy();
  });
  it("shows a suspension on record without deducting anything", async () => {
    api.getUnpaidDays.mockResolvedValue({ month: "2026-03", locked: false, rows: [{ ...ROW, absentDays: 0, shortDays: 0, halfDays: 0, suggestedDays: "0", suspensions: ["2026-03-10 to 2026-03-12"] }] });
    render(<UnpaidDaysSection />);
    expect(await screen.findByText(/Suspension on record: 2026-03-10 to 2026-03-12\. Days they didn't work are already in the suggestion if they have a shift/)).toBeTruthy();
    expect(screen.getByLabelText("Unpaid days for Sam Lee").value).toBe("0");
  });
  it("says when the list was cut short", async () => {
    api.getUnpaidDays.mockResolvedValue({ month: "2026-03", locked: false, truncated: true, rows: [ROW] });
    render(<UnpaidDaysSection />);
    expect(await screen.findByText(/Only the first 1,000 people are shown/)).toBeTruthy();
  });
  it("starts from the suggestion and confirms what HR enters with a reason", async () => {
    api.getUnpaidDays.mockResolvedValue({ month: "2026-03", locked: false, rows: [ROW] }); api.confirmUnpaidDays.mockResolvedValue({});
    render(<UnpaidDaysSection />);
    const days = await screen.findByLabelText("Unpaid days for Sam Lee");
    expect(days.value).toBe("3.5");
    fireEvent.change(days, { target: { value: "3" } });
    fireEvent.change(screen.getByLabelText("Reason for Sam Lee"), { target: { value: "Short day excused" } });
    fireEvent.click(screen.getByRole("button", { name: "Confirm Sam Lee" }));
    await waitFor(() => expect(api.confirmUnpaidDays).toHaveBeenCalledWith({ employeeId: "e1", month: expect.stringMatching(/^\d{4}-\d{2}$/), days: "3", reason: "Short day excused" }));
  });
  it("shows what was confirmed and freezes everything once payroll is approved", async () => {
    api.getUnpaidDays.mockResolvedValue({ month: "2026-03", locked: true, rows: [{ ...ROW, confirmedDays: "3", reason: "Excused" }] });
    render(<UnpaidDaysSection />);
    expect((await screen.findByLabelText("Unpaid days for Sam Lee")).value).toBe("3");
    expect(screen.getByText(/Payroll for this month or a later one is approved/)).toBeTruthy();
    expect(screen.getByRole("button", { name: "Update Sam Lee" }).disabled).toBe(true);
  });
  it("hides for people who aren't HR administrators and reports a load failure otherwise", async () => {
    api.getUnpaidDays.mockRejectedValue({ response: { status: 403 } });
    const { container, unmount } = render(<UnpaidDaysSection />);
    await waitFor(() => expect(api.getUnpaidDays).toHaveBeenCalled());
    await waitFor(() => expect(screen.queryByRole("status")).toBeNull());
    expect(container.querySelector("section")).toBeNull();
    unmount();
    api.getUnpaidDays.mockRejectedValue({ response: { status: 500 } });
    render(<UnpaidDaysSection />);
    expect(await screen.findByText(/Couldn't load this month/)).toBeTruthy();
  });
  it("says when nobody has absences", async () => {
    api.getUnpaidDays.mockResolvedValue({ month: "2026-03", locked: false, rows: [] });
    render(<UnpaidDaysSection />);
    expect(await screen.findByText(/Nobody has absences to review/)).toBeTruthy();
  });
});
