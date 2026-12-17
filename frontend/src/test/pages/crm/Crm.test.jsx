import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const api = vi.hoisted(() => ({
  crmStatus: vi.fn(), crmMe: vi.fn(), crmSummary: vi.fn(), listRecords: vi.fn(), createRecord: vi.fn(), getBoard: vi.fn(), getPipelines: vi.fn(),
  moveDeal: vi.fn(), getRecord: vi.fn(), getTimeline: vi.fn(), getAudit: vi.fn(), getDealHistory: vi.fn(), convertLead: vi.fn(), createActivity: vi.fn(),
  setLeadStatus: vi.fn(), archiveRecord: vi.fn(), completeActivity: vi.fn(),
}));
vi.mock("../../../api/crm", () => ({ getCustomFields: () => Promise.resolve({}), ...api }));

import CrmLayout from "../../../pages/crm/CrmLayout";
import CrmHome from "../../../pages/crm/CrmHome";
import CrmList from "../../../pages/crm/CrmList";
import CrmRecord from "../../../pages/crm/CrmRecord";
import DealsBoard from "../../../pages/crm/DealsBoard";
import { toBody, money, cell, KINDS } from "../../../pages/crm/crmConfig";

const ADMIN_CAN = { COMPANY: ["READ", "CREATE", "UPDATE", "DELETE"], CONTACT: ["READ", "CREATE", "UPDATE"], LEAD: ["READ", "CREATE", "UPDATE"], DEAL: ["READ", "CREATE", "UPDATE"], ACTIVITY: ["READ", "CREATE", "UPDATE"] };

function app(path) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/crm" element={<CrmLayout />}>
          <Route index element={<CrmHome />} />
          <Route path="leads" element={<CrmList kind="leads" />} />
          <Route path="companies" element={<CrmList kind="companies" />} />
          <Route path="deals" element={<DealsBoard />} />
          <Route path=":kind/:id" element={<CrmRecord />} />
        </Route>
      </Routes>
    </MemoryRouter>
  );
}

beforeEach(() => {
  Object.values(api).forEach((m) => m.mockReset());
  api.listRecords.mockResolvedValue({ items: [], total: 0, page: 0, size: 25 });
  api.crmStatus.mockResolvedValue({ enabled: true, allowed: true });
  api.crmMe.mockResolvedValue({ email: "a@b.c", role: "CRM_ADMIN", can: ADMIN_CAN });
});

describe("CRM config helpers", () => {
  it("builds a request body: lists become arrays, numbers numbers, blanks dropped", () => {
    expect(toBody(KINDS.deals.fields, { name: " Big ", amount: "1500000", nextStep: "  " })).toEqual({ name: "Big", amount: 1500000 });
    expect(toBody(KINDS.contacts.fields, { firstName: "A", emails: "a@x.com" })).toEqual({ firstName: "A", emails: ["a@x.com"] });
  });
  it("formats rupees and never invents a value", () => {
    expect(money(1500000, "INR")).toContain("15,00,000");
    expect(money(null, "INR")).toBe("—");
    expect(cell({ emails: ["a@x.com", "b@x.com"] }, "emails")).toBe("a@x.com +1");
  });
});

describe("CRM layout", () => {
  it("says plainly when the CRM is switched off", async () => {
    api.crmStatus.mockResolvedValue({ enabled: false });
    app("/crm");
    expect(await screen.findByText("The CRM isn't turned on")).toBeInTheDocument();
  });
  it("says why access is denied", async () => {
    api.crmStatus.mockResolvedValue({ enabled: true, allowed: false, reason: "You aren't a member of this workspace." });
    app("/crm");
    expect(await screen.findByText("You aren't a member of this workspace.")).toBeInTheDocument();
  });
  it("shows real counts and the weighted pipeline on Home, and an honest empty state", async () => {
    api.crmSummary.mockResolvedValue({ leads: 3, hotLeads: 1, openDeals: 2, companies: 4, contacts: 5, openValueByCurrency: { INR: 1500000 }, weightedValueByCurrency: { INR: 750000 } });
    app("/crm");
    expect(await screen.findByText("Open leads")).toBeInTheDocument();
    expect(screen.getByText(/weighted by probability/)).toBeInTheDocument();
  });
  it("Home with no data invites the first record instead of showing zeros as a dashboard", async () => {
    api.crmSummary.mockResolvedValue({ leads: 0, hotLeads: 0, openDeals: 0, companies: 0, contacts: 0, openValueByCurrency: {}, weightedValueByCurrency: {} });
    app("/crm");
    expect(await screen.findByText("Start your pipeline")).toBeInTheDocument();
  });
});

describe("CRM lists", () => {
  it("lists records and links to each", async () => {
    api.listRecords.mockResolvedValue({ items: [{ id: "c1", name: "ABC Technologies", type: "PROSPECT", industry: "IT", ownerEmail: "a@b.c" }], total: 1, page: 0, size: 25 });
    app("/crm/companies");
    const link = await screen.findByRole("link", { name: "ABC Technologies" });
    expect(link).toHaveAttribute("href", "/crm/companies/c1");
  });
  it("shows the server's message when loading fails, with a retry", async () => {
    api.listRecords.mockRejectedValueOnce({ response: { data: { message: "Your CRM role doesn't reach these records." } } });
    api.listRecords.mockResolvedValueOnce({ items: [], total: 0, page: 0, size: 25 });
    app("/crm/companies");
    expect(await screen.findByRole("alert")).toHaveTextContent("Your CRM role doesn't reach these records.");
    fireEvent.click(screen.getByRole("button", { name: "Try again" }));
    expect(await screen.findByText("No companies yet")).toBeInTheDocument();
  });
  it("hides Add for roles that cannot create", async () => {
    api.crmMe.mockResolvedValue({ email: "r@b.c", role: "READ_ONLY", can: { COMPANY: ["READ"] } });
    api.listRecords.mockResolvedValue({ items: [], total: 0, page: 0, size: 25 });
    app("/crm/companies");
    await screen.findByText("No companies yet");
    expect(screen.queryByRole("button", { name: "Add company" })).not.toBeInTheDocument();
  });
  it("creating a company that looks like an existing one shows the match and lets the person confirm", async () => {
    api.listRecords.mockResolvedValue({ items: [], total: 0, page: 0, size: 25 });
    api.createRecord.mockRejectedValueOnce({ response: { data: { code: "POSSIBLE_DUPLICATE", message: "A company like \"ABC\" already exists.", matches: [{ id: "c9", name: "ABC Technologies Pvt Ltd" }] } } });
    api.createRecord.mockResolvedValueOnce({ id: "c10", name: "ABC" });
    app("/crm/companies");
    fireEvent.click(await screen.findByRole("button", { name: "Add company" }));
    fireEvent.change(screen.getByLabelText(/Company name/), { target: { value: "ABC" } });
    fireEvent.click(screen.getByRole("button", { name: "Add" }));
    expect(await screen.findByRole("link", { name: "ABC Technologies Pvt Ltd" })).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Add anyway" }));
    await waitFor(() => expect(api.createRecord).toHaveBeenLastCalledWith("companies", { name: "ABC" }, true));
  });
});

describe("Deals board", () => {
  const cols = [
    { stage: { id: "qualification", name: "Qualification" }, deals: [{ id: "d1", name: "ABC rollout", amount: 1500000, currency: "INR", stageId: "qualification" }], count: 1, total: 1500000, weighted: 150000, currency: "INR" },
    { stage: { id: "proposal", name: "Proposal" }, deals: [], count: 0, total: 0, weighted: 0, currency: "INR" },
  ];
  beforeEach(() => {
    api.getBoard.mockResolvedValue(cols);
    api.getPipelines.mockResolvedValue([{ defaultPipeline: true, stages: [{ id: "won", name: "Closed won", type: "WON" }, { id: "lost", name: "Closed lost", type: "LOST" }] }]);
  });
  it("shows deals per stage with value and weighted value", async () => {
    app("/crm/deals");
    expect(await screen.findByRole("link", { name: "ABC rollout" })).toBeInTheDocument();
    expect(screen.getAllByText(/weighted/).length).toBe(2);
  });
  it("asks the server to move a deal and survives a refused move", async () => {
    api.moveDeal.mockRejectedValue({ response: { data: { code: "STAGE_RULES", message: "Fill in amount before moving to Proposal." } } });
    app("/crm/deals");
    fireEvent.change(await screen.findByLabelText("Move ABC rollout"), { target: { value: "proposal" } });
    await waitFor(() => expect(api.moveDeal).toHaveBeenCalledWith("d1", { stageId: "proposal" }));
  });
  it("marking a deal lost needs a reason", async () => {
    api.moveDeal.mockResolvedValue({});
    app("/crm/deals");
    fireEvent.click(await screen.findByRole("button", { name: "Lost" }));
    const mark = screen.getByRole("button", { name: "Mark lost" });
    expect(mark).toBeDisabled();
    fireEvent.change(screen.getByLabelText(/Why was ABC rollout lost/), { target: { value: "Budget cut" } });
    fireEvent.click(mark);
    await waitFor(() => expect(api.moveDeal).toHaveBeenCalledWith("d1", { stageId: "lost", lostReason: "Budget cut" }));
  });
});

describe("Record page", () => {
  it("opens a lead with its score reasons and converts it into a deal, offering existing companies when there is a duplicate", async () => {
    api.getRecord.mockResolvedValue({ id: "l1", displayName: "Priya Rao", companyName: "ABC Technologies", status: "QUALIFIED", scoreCategory: "HOT", score: 55, scoreExplanation: [{ label: "Senior job title", points: 15 }], ownerEmail: "a@b.c" });
    api.getTimeline.mockResolvedValue({ items: [] });
    api.getAudit.mockResolvedValue([]);
    api.convertLead.mockRejectedValueOnce({ response: { data: { code: "POSSIBLE_DUPLICATE", message: "A company like \"ABC Technologies\" already exists.", matches: [{ id: "c9", name: "ABC Technologies Pvt Ltd" }] } } });
    api.convertLead.mockResolvedValueOnce({ contact: { id: "k1" }, deal: { id: "d7" } });
    app("/crm/leads/l1");
    expect(await screen.findByText(/Senior job title \(\+15\)/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Convert" }));
    fireEvent.change(screen.getByLabelText("Deal amount"), { target: { value: "1500000" } });
    fireEvent.click(screen.getByRole("button", { name: "Convert lead" }));
    fireEvent.click(await screen.findByRole("button", { name: "Use this company" }));
    await waitFor(() => expect(api.convertLead).toHaveBeenLastCalledWith("l1", { deal: { name: "ABC Technologies — new deal", amount: 1500000 }, companyId: "c9" }));
  });
  it("logs a follow-up as a planned activity linked to the record", async () => {
    api.getRecord.mockResolvedValue({ id: "d1", name: "ABC rollout", amount: 1500000, currency: "INR", status: "OPEN", ownerEmail: "a@b.c" });
    api.getTimeline.mockResolvedValue({ items: [] });
    api.getDealHistory.mockResolvedValue([]);
    api.createActivity.mockResolvedValue({});
    app("/crm/deals/d1");
    await screen.findByLabelText("Log an activity");
    fireEvent.change(screen.getByLabelText("Activity type"), { target: { value: "FOLLOW_UP" } });
    fireEvent.change(screen.getByLabelText("Subject"), { target: { value: "Send proposal" } });
    fireEvent.change(screen.getByLabelText("Due"), { target: { value: "2027-01-05T10:00" } });
    fireEvent.click(screen.getByRole("button", { name: "Log" }));
    await waitFor(() => expect(api.createActivity).toHaveBeenCalled());
    const body = api.createActivity.mock.calls[0][0];
    expect(body).toMatchObject({ type: "FOLLOW_UP", subject: "Send proposal", status: "PLANNED", links: ["DEAL:d1"] });
    expect(body.dueAt).toMatch(/^2027-01-05T/);
  });
  it("shows a plain message when the record can't be opened", async () => {
    api.getRecord.mockRejectedValue({ response: { data: { message: "That deal doesn't exist, or you don't have access to it." } } });
    app("/crm/deals/zzz");
    expect(await screen.findByText("That deal doesn't exist, or you don't have access to it.")).toBeInTheDocument();
  });
});
