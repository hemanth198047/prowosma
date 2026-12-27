import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent, within } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const api = vi.hoisted(() => ({
  crmStatus: vi.fn(), crmMe: vi.fn(), getAccounts: vi.fn(), getRules: vi.fn(), getApprovals: vi.fn(), decideApproval: vi.fn(), cancelApproval: vi.fn(), createRule: vi.fn(), updateRule: vi.fn(), deleteRule: vi.fn(), getRuns: vi.fn(), getReportSummary: vi.fn(),
}));
vi.mock("../../../api/crm", () => ({ getCrmDashboards: () => Promise.resolve([]), createCrmDashboard: vi.fn(), updateCrmDashboard: vi.fn(), deleteCrmDashboard: vi.fn(), runCrmDashboard: vi.fn(), reportPdf: vi.fn(), savedReportPdf: vi.fn(), getApprovalCover: () => Promise.resolve({ coverEmail: null }), setApprovalCover: vi.fn(), clearApprovalCover: vi.fn(), getCustomFields: () => Promise.resolve({}), getSavedReports: () => Promise.resolve([]), getPriceBooks: () => Promise.resolve([]), getAcceptanceLinks: () => Promise.resolve([]), ...api }));

import CrmLayout from "../../../pages/crm/CrmLayout";
import SuccessView from "../../../pages/crm/SuccessView";
import ReportsView from "../../../pages/crm/ReportsView";
import AutomationView from "../../../pages/crm/AutomationView";

function app(path) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/crm" element={<CrmLayout />}>
          <Route path="success" element={<SuccessView />} />
          <Route path="reports" element={<ReportsView />} />
          <Route path="automations" element={<AutomationView />} />
        </Route>
      </Routes>
    </MemoryRouter>
  );
}
const adminCan = { SETTINGS: ["READ", "CONFIGURE"], HEALTH: ["READ"], DEAL: ["READ"], LEAD: ["READ"] };

beforeEach(() => {
  Object.values(api).forEach((m) => m.mockReset());
  api.crmStatus.mockResolvedValue({ enabled: true, allowed: true });
  api.crmMe.mockResolvedValue({ email: "a@a.com", role: "CRM_ADMIN", can: adminCan });
});

describe("tabs", () => {
  it("shows Automations to everyone (approvers need it), and Reports when any reportable record can be read", async () => {
    api.crmMe.mockResolvedValue({ email: "r@a.com", role: "SALES_REP", can: { DEAL: ["READ"] } });
    api.getReportSummary.mockResolvedValue({ hidden: [], partial: [] });
    app("/crm/reports");
    await screen.findByRole("navigation", { name: "CRM sections" });
    expect(screen.getByRole("link", { name: "Reports" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Automations" })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Customer success" })).not.toBeInTheDocument();
  });
});

describe("Customer success", () => {
  const data = { ignored: [], isPartial: false, accounts: [
    { companyId: "c1", name: "ABC Technologies", band: "RED", score: 40, reasons: [{ text: "2 ticket(s) missed their response or resolution target", points: -30 }], openTickets: 2, daysSinceContact: 70, contractEnds: "2027-03-31" },
    { companyId: "c2", name: "Newco", band: "UNKNOWN", score: null, reasons: [{ text: "No tickets, activity or contract yet, so there is nothing to judge.", points: 0 }], openTickets: 0, daysSinceContact: null, contractEnds: null },
  ] };
  it("shows each account's band in words, and the reasons on request", async () => {
    api.getAccounts.mockResolvedValue(data);
    app("/crm/success");
    expect(await screen.findByRole("link", { name: "ABC Technologies" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /At risk · 40/ })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Not enough information" })).toBeInTheDocument();
    expect(screen.queryByText(/missed their response/)).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: /At risk · 40/ }));
    expect(screen.getByText(/missed their response or resolution target \(-30\)/)).toBeInTheDocument();
    expect(screen.getByText("Never logged")).toBeInTheDocument();
  });
  it("says which sources were left out of the scores", async () => {
    api.getAccounts.mockResolvedValue({ ...data, ignored: ["tickets"] });
    app("/crm/success");
    expect(await screen.findByText(/can't read tickets, so the scores leave those out/)).toBeInTheDocument();
  });
  it("filters by band through the server, and an empty list explains how to get customers", async () => {
    api.getAccounts.mockResolvedValueOnce({ ignored: [], accounts: [] });
    app("/crm/success");
    expect(await screen.findByText("No customers yet")).toBeInTheDocument();
    api.getAccounts.mockResolvedValueOnce({ ignored: [], accounts: [] });
    fireEvent.change(screen.getByLabelText("Health"), { target: { value: "RED" } });
    await waitFor(() => expect(api.getAccounts).toHaveBeenLastCalledWith("RED"));
    expect(await screen.findByText("No accounts in this group")).toBeInTheDocument();
  });
});

describe("Reports", () => {
  const rep = {
    dealScope: "OWN", leadScope: "OWN", hidden: [], partial: [],
    pipeline: [{ stage: "Qualification", count: 1, total: { INR: 1500000 }, weighted: { INR: 150000 } }, { stage: "Proposal", count: 0, total: {}, weighted: {} }],
    forecast: { INR: { "2027-03": { count: 1, total: 1500000, weighted: 150000 }, none: { count: 1, total: 300000, weighted: 30000 } } },
    winLoss: { won: 3, lost: 1, winRatePct: 75.0, avgCycleDays: 30, wonByOwner: { "rep@a.com": { INR: 4500000 } }, lossReasons: [{ reason: "budget cut", count: 1 }], periodDays: 365 },
    leadSources: [{ source: "REFERRAL", leads: 2, converted: 1, conversionPct: 50.0 }],
    tickets: { total: 4, open: 2, missedTarget: 1, avgResolutionHours: 5.5 },
    renewals: [{ contractId: "k1", number: "C-2027-0001", title: "ABC licence", value: 1770000, currency: "INR", endDate: "2027-02-10", daysLeft: 20, renewalOpen: false }],
  };
  it("shows real figures with the scope in words", async () => {
    api.getReportSummary.mockResolvedValue(rep);
    app("/crm/reports");
    expect(await screen.findByText(/Deal figures cover your own deals/)).toBeInTheDocument();
    expect(screen.getByText("75%", { exact: false })).toBeInTheDocument();
    expect(screen.getByText("No close date set")).toBeInTheDocument();
    expect(screen.getByText("REFERRAL")).toBeInTheDocument();
    expect(screen.getByText(/average 5.5 hours to resolve/)).toBeInTheDocument();
    expect(screen.getByText("Not started")).toBeInTheDocument();
  });
  it("names the sections a role cannot read instead of showing zeros", async () => {
    api.getReportSummary.mockResolvedValue({ hidden: ["pipeline", "forecast", "winLoss", "leadSources", "renewals"], partial: [], tickets: { total: 0, open: 0, missedTarget: 0, openByPriority: {} } });
    app("/crm/reports");
    expect(await screen.findByText(/can't read them: Pipeline, Forecast, Win and loss, Lead sources, Renewals/)).toBeInTheDocument();
    expect(screen.queryByLabelText("Pipeline")).not.toBeInTheDocument();
    expect(screen.getByText("No tickets yet.")).toBeInTheDocument();
  });
  it("says when a figure was computed from a capped number of records, and that scheduled e-mail reports don't exist", async () => {
    api.getReportSummary.mockResolvedValue({ ...rep, partial: ["open deals"] });
    app("/crm/reports");
    expect(await screen.findByText(/most recent 2,000 records: open deals/)).toBeInTheDocument();
    expect(screen.getByText(/can't be scheduled to arrive by e-mail yet/)).toBeInTheDocument();
  });
  it("empty data reads as empty, not as a dashboard of zeros", async () => {
    api.getReportSummary.mockResolvedValue({ hidden: [], partial: [], pipeline: [{ stage: "Qualification", count: 0, total: {}, weighted: {} }], forecast: {}, winLoss: { won: 0, lost: 0, periodDays: 365, wonByOwner: {}, lossReasons: [] }, leadSources: [], tickets: { total: 0 }, renewals: [] });
    app("/crm/reports");
    expect(await screen.findByText("No open deals.")).toBeInTheDocument();
    expect(screen.getByText("No closed deals yet.")).toBeInTheDocument();
    expect(screen.getByText("None due.")).toBeInTheDocument();
  });
});

describe("Automations", () => {
  beforeEach(() => { api.getApprovals.mockResolvedValue([]); });
  const rule = { id: "r1", name: "Chase proposals", enabled: true, event: "DEAL_STAGE_CHANGED", conditions: [{ field: "stageId", op: "EQUALS", value: "proposal" }], actions: [{ type: "CREATE_FOLLOW_UP", params: { subject: "Chase the proposal", dueInDays: "3" } }], lastRunAt: null };
  it("describes a rule in a sentence, lists the run log and toggles a rule", async () => {
    api.getRules.mockResolvedValue([rule]);
    api.getRuns.mockResolvedValue([{ id: "u1", at: "2027-01-05T10:00:00Z", ruleName: "Chase proposals", status: "DONE", message: "created follow-up \"Chase the proposal\"" }]);
    api.updateRule.mockResolvedValue({});
    app("/crm/automations");
    expect(await screen.findByText(/When a deal changes stage and stageId is proposal, then create a follow-up/)).toBeInTheDocument();
    expect(screen.getByText(/hasn't run yet/)).toBeInTheDocument();
    expect(screen.getByText(/created follow-up "Chase the proposal"/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Turn off" }));
    await waitFor(() => expect(api.updateRule).toHaveBeenCalledWith("r1", { enabled: false }));
  });
  it("saves a new rule with the person's condition and action, and shows the server's reason when it is refused", async () => {
    api.getRules.mockResolvedValue([]);
    api.getRuns.mockResolvedValue([]);
    api.createRule.mockRejectedValueOnce({ response: { data: { message: "A follow-up is attached to a company, lead or deal, so it can't be created from a ticket event." } } });
    api.createRule.mockResolvedValueOnce({});
    app("/crm/automations");
    expect(await screen.findByText("No automations yet")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Add rule" }));
    const form = screen.getByRole("form", { name: "New rule" });
    fireEvent.change(within(form).getByLabelText("Name"), { target: { value: "Big deals" } });
    fireEvent.change(within(form).getByLabelText("Field"), { target: { value: "amount" } });
    fireEvent.change(within(form).getByLabelText("Condition"), { target: { value: "GT" } });
    fireEvent.change(within(form).getByLabelText("Value"), { target: { value: "1000000" } });
    fireEvent.change(within(form).getByLabelText("Follow-up subject"), { target: { value: "Call the buyer" } });
    fireEvent.click(within(form).getByRole("button", { name: "Save rule" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("can't be created from a ticket event");
    fireEvent.click(within(form).getByRole("button", { name: "Save rule" }));
    await waitFor(() => expect(api.createRule).toHaveBeenCalledTimes(2));
    expect(api.createRule.mock.calls[1][0]).toEqual({ name: "Big deals", event: "DEAL_STAGE_CHANGED", conditions: [{ field: "amount", op: "GT", value: "1000000" }], actions: [{ type: "CREATE_FOLLOW_UP", params: { subject: "Call the buyer", dueInDays: "3" } }] });
  });
  it("a rule with no condition is saved with an empty condition list", async () => {
    api.getRules.mockResolvedValue([]); api.getRuns.mockResolvedValue([]); api.createRule.mockResolvedValue({});
    app("/crm/automations");
    fireEvent.click(await screen.findByRole("button", { name: "Add rule" }));
    const form = screen.getByRole("form", { name: "New rule" });
    fireEvent.change(within(form).getByLabelText("Name"), { target: { value: "All new leads" } });
    fireEvent.change(within(form).getByLabelText("Then"), { target: { value: "ADD_TAG" } });
    fireEvent.change(within(form).getByLabelText("Tag"), { target: { value: "new" } });
    fireEvent.change(within(form).getByLabelText("When"), { target: { value: "LEAD_CREATED" } });
    fireEvent.click(within(form).getByRole("button", { name: "Save rule" }));
    await waitFor(() => expect(api.createRule).toHaveBeenCalled());
    expect(api.createRule.mock.calls[0][0]).toMatchObject({ event: "LEAD_CREATED", conditions: [], actions: [{ type: "ADD_TAG", params: { tag: "new" } }] });
  });
  it("lets someone who only approves (refused the rule list) still see and decide their approvals", async () => {
    const refused = Object.assign(new Error("no"), { response: { status: 403 } });
    api.getRules.mockRejectedValue(refused); api.getRuns.mockRejectedValue(refused);
    const wait = { id: "p9", title: "Check this deal", recordName: "Acme renewal", recordId: "d7", recordType: "DEAL", currentStep: 0, steps: [{ approverEmail: "me@x.test", status: "WAITING" }], status: "PENDING" };
    api.getApprovals.mockImplementation((mine) => Promise.resolve(mine ? [wait] : []));
    app("/crm/automations");
    const box = await screen.findByRole("region", { name: "Waiting for your approval" });
    expect(box.textContent).toMatch(/Check this deal/);
    expect(within(box).getByRole("link", { name: "Acme renewal" }).getAttribute("href")).toBe("/crm/deals/d7");
    expect(screen.queryByRole("button", { name: "Add rule" })).toBeNull();
  });
  it("lets an approver decide when it is their turn, and saves a rule that asks for approval first", async () => {
    api.getRules.mockResolvedValue([]); api.getRuns.mockResolvedValue([]); api.createRule.mockResolvedValue({});
    const wait = { id: "p1", title: "Check this lead", recordType: "LEAD", currentStep: 0, steps: [{ approverEmail: "me@x.test", status: "WAITING" }, { approverEmail: "b@x.test", status: "WAITING" }], status: "PENDING" };
    api.getApprovals.mockImplementation((mine) => Promise.resolve(mine ? [wait] : [wait]));
    api.decideApproval.mockResolvedValue({});
    app("/crm/automations");
    const box = await screen.findByRole("region", { name: "Waiting for your approval" });
    fireEvent.click(within(box).getByRole("button", { name: "Approve" }));
    await waitFor(() => expect(api.decideApproval).toHaveBeenCalledWith("p1", "APPROVE", ""));
    fireEvent.click(screen.getByRole("button", { name: "Add rule" }));
    const form = screen.getByRole("form", { name: "New rule" });
    fireEvent.change(within(form).getByLabelText("Name"), { target: { value: "Big lead" } });
    fireEvent.change(within(form).getByLabelText("Then"), { target: { value: "ADD_TAG" } });
    fireEvent.change(within(form).getByLabelText("Tag"), { target: { value: "ok" } });
    fireEvent.click(within(form).getByLabelText(/Ask for approval first/));
    fireEvent.change(within(form).getByLabelText("Approvers"), { target: { value: "a@x.test, b@x.test" } });
    fireEvent.click(within(form).getByRole("button", { name: "Save rule" }));
    await waitFor(() => expect(api.createRule).toHaveBeenCalled());
    expect(api.createRule.mock.calls[0][0].actions).toEqual([{ type: "REQUEST_APPROVAL", params: { approvers: "a@x.test, b@x.test", title: "Big lead" } }, { type: "ADD_TAG", params: { tag: "ok" } }]);
  });
});
