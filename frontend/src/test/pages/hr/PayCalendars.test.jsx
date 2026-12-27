import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor, within } from "@testing-library/react";

const api = vi.hoisted(() => ({
  getPayCalendars: vi.fn(), createPayCalendar: vi.fn(), savePayCalendar: vi.fn(), getPayCalendarMembers: vi.fn(), assignPayCalendar: vi.fn(),
  getPayRuns: vi.fn(), calculatePayRun: vi.fn(), approvePayRun: vi.fn(), postPayRun: vi.fn(), getRunPayslips: vi.fn(), downloadBankFile: vi.fn()
}));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../pages/crm/download", () => ({ saveBlob: vi.fn() }));
import PayCalendarsSection, { periodStarts } from "../../../pages/hr/PayCalendarsSection";

const WEEKLY = { id: "o:cal:ab12", code: "ab12", name: "Weekly crew", frequency: "WEEKLY", anchorDate: "2025-03-01", payDay: 3, inputCutoffDay: 0, active: true, hasRuns: false };
const PEOPLE = [{ employeeId: "e1", employeeNumber: "E1", name: "Asha Rao", calendarId: null, calendarName: "Default (monthly)", since: null }];

beforeEach(() => {
  vi.clearAllMocks();
  api.getPayCalendars.mockResolvedValue([WEEKLY]); api.getPayCalendarMembers.mockResolvedValue(PEOPLE); api.getPayRuns.mockResolvedValue([]);
});

describe("period starts", () => {
  it("lists weekly periods aligned to the first day, newest first", () => {
    expect(periodStarts(WEEKLY, 3, "2025-03-18")).toEqual(["2025-03-15", "2025-03-08", "2025-03-01"]);
  });
  it("lists fortnights and months", () => {
    expect(periodStarts({ ...WEEKLY, frequency: "FORTNIGHTLY" }, 2, "2025-03-18")).toEqual(["2025-03-15", "2025-03-01"]);
    expect(periodStarts({ frequency: "MONTHLY" }, 3, "2025-02-10")).toEqual(["2025-02-01", "2025-01-01", "2024-12-01"]);
  });
});

describe("pay calendars", () => {
  it("adds a weekly calendar with its first day and pay day", async () => {
    api.createPayCalendar.mockResolvedValue({});
    render(<PayCalendarsSection />);
    await screen.findByRole("table", { name: "Pay calendars" });
    fireEvent.change(screen.getByLabelText("Calendar name"), { target: { value: "Night shift" } });
    fireEvent.change(screen.getByLabelText("First day of a pay period"), { target: { value: "2025-03-01" } });
    fireEvent.change(screen.getByLabelText("Pay day"), { target: { value: "2" } });
    fireEvent.click(screen.getByRole("button", { name: "Add calendar" }));
    await waitFor(() => expect(api.createPayCalendar).toHaveBeenCalledWith({ name: "Night shift", frequency: "WEEKLY", anchorDate: "2025-03-01", payDay: 2, paidInNextMonth: false, inputCutoffDay: 0 }));
  });

  it("moves a person and shows why a move is refused", async () => {
    api.assignPayCalendar.mockRejectedValueOnce({ response: { data: { message: "The change must start on the first day of a pay period." } } }).mockResolvedValueOnce({});
    render(<PayCalendarsSection />);
    await screen.findByText("Asha Rao");
    fireEvent.change(screen.getByLabelText("Move Asha Rao to"), { target: { value: WEEKLY.id } });
    fireEvent.change(screen.getByLabelText("Move Asha Rao from"), { target: { value: "2025-03-08" } });
    fireEvent.click(screen.getByRole("button", { name: "Move Asha Rao" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("first day of a pay period");
    expect(api.assignPayCalendar).toHaveBeenCalledWith("e1", { calendarId: WEEKLY.id, effectiveFrom: "2025-03-08" });
    fireEvent.change(screen.getByLabelText("Move Asha Rao from"), { target: { value: "2025-03-01" } });
    fireEvent.click(screen.getByRole("button", { name: "Move Asha Rao" }));
    await waitFor(() => expect(api.assignPayCalendar).toHaveBeenCalledTimes(2));
  });

  it("calculates and approves one period under its own key, and says whether it is the month's last run", async () => {
    const anchor = new Date(Date.now() - 20 * 86400000).toISOString().slice(0, 10), cal = { ...WEEKLY, anchorDate: anchor };
    const first = periodStarts(cal, 1)[0], key = `ab12~${first}`;
    api.getPayCalendars.mockResolvedValue([cal]);
    const run = { id: "r", key, calendarId: WEEKLY.id, month: first.slice(0, 7), periodStart: first, periodEnd: first, closing: false, status: "CALCULATED", paymentDate: "2099-01-10", employeeCount: 1, totalGross: "12000.00", totalDeductions: "0.00", totalNet: "12000.00", currency: "INR", skipped: [] };
    api.getPayRuns.mockResolvedValue([run]);
    api.calculatePayRun.mockResolvedValue({}); api.approvePayRun.mockResolvedValue({});
    render(<PayCalendarsSection />);
    await screen.findByRole("table", { name: "Pay calendars" });
    fireEvent.change(screen.getByLabelText("Run calendar"), { target: { value: WEEKLY.id } });
    fireEvent.change(screen.getByLabelText("Period"), { target: { value: first } });
    expect(await screen.findByText(/Not the last run of/)).toBeInTheDocument();
    expect(screen.getByText(/pay date 2099-01-10/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Approve" }));
    await waitFor(() => expect(api.approvePayRun).toHaveBeenCalledWith(key));
    fireEvent.click(screen.getByRole("button", { name: "Recalculate" }));
    await waitFor(() => expect(api.calculatePayRun).toHaveBeenCalledWith(key));
  });

  it("does not offer a different frequency or first day once a calendar has runs", async () => {
    api.getPayCalendars.mockResolvedValue([{ ...WEEKLY, hasRuns: true }]);
    render(<PayCalendarsSection />);
    expect(await screen.findByText(/frequency and first day are fixed/)).toBeInTheDocument();
  });
});
