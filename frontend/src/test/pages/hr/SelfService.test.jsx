import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";

const api = vi.hoisted(() => ({ getSelfHome: vi.fn(), getSelfTeam: vi.fn(), getChangeRequests: vi.fn(), submitChangeRequest: vi.fn(), cancelChangeRequest: vi.fn(), decideChangeRequest: vi.fn() }));
const outlet = vi.hoisted(() => ({ admin: false }));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
vi.mock("react-router-dom", async (orig) => ({ ...(await orig()), useOutletContext: () => ({ admin: outlet.admin }) }));
import MyHrView from "../../../pages/hr/MyHrView";
import MyTeamView from "../../../pages/hr/MyTeamView";

const HOME = { employeeId: "me1", name: "Asha Rao", employeeNumber: "EMP-0001", joinDate: "2026-01-05", manager: "Boss B", probationEndDate: null, leaveBalances: [{ typeId: "l", type: "Casual", available: 8, pending: 1, used: 2 }], pendingLeave: 1, upcomingLeave: [], openTasks: 2, policiesToAcknowledge: 1, openHelpdesk: 0, pendingAttendanceFixes: 0, pendingChangeRequests: 0, expiringDocuments: [{ id: "d", title: "Visa", expiresOn: "2026-12-30", expired: false }], isManager: true };
const R = (o) => ({ id: "r1", employee: "Asha Rao", status: "PENDING", requested: { lastName: "Nair" }, current: { lastName: "Rao" }, reason: "Marriage", createdAt: "2026-12-25T00:00:00Z", ...o });
const wrap = (ui) => render(<MemoryRouter>{ui}</MemoryRouter>);

describe("MyHrView", () => {
  beforeEach(() => { vi.clearAllMocks(); outlet.admin = false; api.getSelfHome.mockResolvedValue(HOME); api.getChangeRequests.mockResolvedValue([]); });

  it("shows my balances, what waits for me and expiring documents", async () => {
    wrap(<MyHrView />);
    expect(await screen.findByText("Asha Rao")).toBeTruthy();
    expect(screen.getByText("Casual")).toBeTruthy();
    expect(screen.getByText(/2 tasks for you/)).toBeTruthy();
    expect(screen.getByText(/Visa: expires 2026-12-30/)).toBeTruthy();
    expect(screen.getByText(/Open My team/)).toBeTruthy();
    expect(screen.getByText(/Open my full profile/).getAttribute("href")).toBe("/hr/employees/me1");
  });

  it("sends only the details I filled in, with a reason", async () => {
    api.submitChangeRequest.mockResolvedValue({});
    wrap(<MyHrView />);
    fireEvent.change(await screen.findByLabelText("Last name"), { target: { value: "Nair" } });
    fireEvent.change(screen.getByLabelText("Why"), { target: { value: "Marriage" } });
    fireEvent.click(screen.getByText("Send to HR"));
    await waitFor(() => expect(api.submitChangeRequest).toHaveBeenCalledWith({ changes: { lastName: "Nair" }, reason: "Marriage" }));
  });

  it("does not call the server when nothing was filled in", async () => {
    wrap(<MyHrView />);
    fireEvent.change(await screen.findByLabelText("Why"), { target: { value: "Because" } });
    fireEvent.click(screen.getByText("Send to HR"));
    await new Promise((r) => setTimeout(r, 20));
    expect(api.submitChangeRequest).not.toHaveBeenCalled();
  });

  it("hides the form while one is waiting and lets me cancel it", async () => {
    api.getChangeRequests.mockResolvedValue([R()]);
    api.cancelChangeRequest.mockResolvedValue({});
    wrap(<MyHrView />);
    expect(await screen.findByText(/already have a request waiting/)).toBeTruthy();
    expect(screen.queryByLabelText("Why")).toBeNull();
    fireEvent.click(screen.getByText("Cancel request"));
    await waitFor(() => expect(api.cancelChangeRequest).toHaveBeenCalledWith("r1"));
  });

  it("gives HR an approve button and no queue to ordinary people", async () => {
    wrap(<MyHrView />);
    await screen.findByText("Asha Rao");
    expect(api.getChangeRequests).not.toHaveBeenCalledWith("all", "PENDING");
    expect(screen.queryByText("Change requests waiting for HR")).toBeNull();
  });

  it("lets an HR administrator approve and reject", async () => {
    outlet.admin = true;
    api.getChangeRequests.mockImplementation(async (scope) => (scope === "all" ? [R({ id: "q1", employee: "Ravi K" })] : []));
    api.decideChangeRequest.mockResolvedValue({});
    wrap(<MyHrView />);
    expect(await screen.findByText("Ravi K")).toBeTruthy();
    fireEvent.click(screen.getByText("Approve"));
    await waitFor(() => expect(api.decideChangeRequest).toHaveBeenCalledWith("q1", true, ""));
  });

  it("still shows HR's queue to an administrator who has no employee record of their own", async () => {
    outlet.admin = true;
    api.getSelfHome.mockRejectedValue({ response: { status: 404 } });
    api.getChangeRequests.mockResolvedValue([R({ id: "q9", employee: "Ravi K" })]);
    api.decideChangeRequest.mockResolvedValue({});
    wrap(<MyHrView />);
    expect(await screen.findByText(/don't have an employee record/)).toBeTruthy();
    expect(await screen.findByText("Ravi K")).toBeTruthy();
    expect(screen.queryByText("Nothing waiting.")).toBeNull();
    fireEvent.click(screen.getByText("Approve"));
    await waitFor(() => expect(api.decideChangeRequest).toHaveBeenCalledWith("q9", true, ""));
  });

  it("says the queue failed to load instead of saying nothing is waiting", async () => {
    outlet.admin = true;
    api.getSelfHome.mockResolvedValue(HOME);
    api.getChangeRequests.mockImplementation(async (scope) => { if (scope === "all") throw new Error("down"); return []; });
    wrap(<MyHrView />);
    expect(await screen.findByText(/Couldn't load the requests/)).toBeTruthy();
    expect(screen.queryByText("Nothing waiting.")).toBeNull();
  });

  it("says when there is no employee record and when loading fails", async () => {
    api.getSelfHome.mockRejectedValueOnce({ response: { status: 404 } });
    const { unmount } = wrap(<MyHrView />);
    expect(await screen.findByText(/don't have an employee record/)).toBeTruthy();
    unmount();
    api.getSelfHome.mockRejectedValueOnce({ response: { status: 500 } });
    wrap(<MyHrView />);
    expect(await screen.findByText(/Couldn't load your HR page/)).toBeTruthy();
  });
});

describe("MyTeamView", () => {
  const TEAM = { manages: true, people: 3, awayToday: 1, pendingLeave: 2, pendingAttendanceFixes: 0, away: [{ employeeId: "e1", employee: "Rita R", fromDate: "2026-12-25", toDate: "2026-12-26", halfDay: false, awayToday: true }], probationEnding: [{ employeeId: "e2", employee: "Gus G", probationEndDate: "2026-12-20", overdue: true }], anniversaries: [{ employeeId: "e1", employee: "Rita R", date: "2026-12-30", years: 2 }], newJoiners: [], overdueTasks: [], byEmploymentType: { FULL_TIME: 3 } };
  beforeEach(() => { vi.clearAllMocks(); api.getSelfTeam.mockResolvedValue(TEAM); });

  it("lists who is away, probation to decide and anniversaries", async () => {
    wrap(<MyTeamView />);
    expect(await screen.findByText("3 people")).toBeTruthy();
    expect(screen.getByText("1 away today")).toBeTruthy();
    expect(screen.getByText(/2 leave requests waiting/)).toBeTruthy();
    expect(screen.getByText(/past due, ask HR to confirm/)).toBeTruthy();
    expect(screen.getByText(/2 years on 2026-12-30/)).toBeTruthy();
  });

  it("can narrow to direct reports", async () => {
    wrap(<MyTeamView />);
    fireEvent.change(await screen.findByLabelText("Team scope"), { target: { value: "direct" } });
    await waitFor(() => expect(api.getSelfTeam).toHaveBeenCalledWith("direct"));
  });

  it("tells a non-manager there is no team, and says when loading failed", async () => {
    api.getSelfTeam.mockResolvedValueOnce({ manages: false, people: 0 });
    const { unmount } = wrap(<MyTeamView />);
    expect(await screen.findByText(/Nobody reports to you/)).toBeTruthy();
    unmount();
    api.getSelfTeam.mockRejectedValueOnce(new Error("x"));
    wrap(<MyTeamView />);
    expect(await screen.findByText(/Couldn't load your team/)).toBeTruthy();
  });
});
