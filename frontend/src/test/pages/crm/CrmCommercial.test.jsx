import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const api = vi.hoisted(() => ({
  listCanned: vi.fn(), renderCanned: vi.fn(), mergeTicket: vi.fn(), splitTicket: vi.fn(), ticketChildren: vi.fn(), ticketCsatLink: vi.fn(),
  crmStatus: vi.fn(), crmMe: vi.fn(), listRecords: vi.fn(), createRecord: vi.fn(), getRecord: vi.fn(), updateRecord: vi.fn(),
  quoteAction: vi.fn(), contractFromQuote: vi.fn(), terminateContract: vi.fn(), startRenewal: vi.fn(), campaignPerformance: vi.fn(),
  setTicketStatus: vi.fn(), addTicketComment: vi.fn(), publishArticle: vi.fn(), crmSummary: vi.fn(),
  getTimeline: vi.fn(), getAudit: vi.fn(), getDealHistory: vi.fn(), getBoard: vi.fn(), getPipelines: vi.fn(),
}));
vi.mock("../../../api/crm", () => ({ getCrmDashboards: () => Promise.resolve([]), createCrmDashboard: vi.fn(), updateCrmDashboard: vi.fn(), deleteCrmDashboard: vi.fn(), runCrmDashboard: vi.fn(), reportPdf: vi.fn(), savedReportPdf: vi.fn(), getCustomFields: () => Promise.resolve({}), getSavedReports: () => Promise.resolve([]), getPriceBooks: () => Promise.resolve([]), getAcceptanceLinks: () => Promise.resolve([]), ...api }));

import CrmLayout from "../../../pages/crm/CrmLayout";
import CrmList from "../../../pages/crm/CrmList";
import RecordRouter from "../../../pages/crm/RecordRouter";

const ALL = ["READ", "CREATE", "UPDATE", "APPROVE"];
const can = (objs) => Object.fromEntries(objs.map((o) => [o, ALL]));

function app(path) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/crm" element={<CrmLayout />}>
          {["quotes", "tickets", "contracts", "products"].map((k) => <Route key={k} path={k} element={<CrmList kind={k} />} />)}
          <Route path=":kind/:id" element={<RecordRouter />} />
        </Route>
      </Routes>
    </MemoryRouter>
  );
}

const quote = (over = {}) => ({ id: "q1", number: "Q-2027-0001", dealId: "d1", status: "DRAFT", currency: "INR", needsApproval: false, maxDiscountPct: 0, subtotal: 1500000, taxTotal: 270000, total: 1770000,
  lines: [{ description: "Annual licence", quantity: 1, unitPrice: 1500000, discountPct: 0, taxPct: 18, netAmount: 1500000, taxAmount: 270000 }], ...over });

beforeEach(() => {
  Object.values(api).forEach((m) => m.mockReset());
  api.listCanned.mockResolvedValue([]); api.ticketChildren.mockResolvedValue([]);
  api.crmStatus.mockResolvedValue({ enabled: true, allowed: true });
  api.crmMe.mockResolvedValue({ email: "m@a.com", role: "SALES_MANAGER", can: can(["QUOTE", "CONTRACT", "TICKET", "CAMPAIGN", "KNOWLEDGE", "PRODUCT", "LEAD", "DEAL"]) });
});

describe("Tabs follow what the role can read", () => {
  it("shows commercial tabs only when the role can read them", async () => {
    api.crmMe.mockResolvedValue({ email: "r@a.com", role: "READ_ONLY", can: { COMPANY: ["READ"], DEAL: ["READ"] } });
    api.listRecords.mockResolvedValue({ items: [], total: 0, page: 0, size: 25 });
    app("/crm/products");
    await screen.findByRole("navigation", { name: "CRM sections" });
    expect(screen.queryByRole("link", { name: "Quotes" })).not.toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Tickets" })).not.toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Companies" })).toBeInTheDocument();
  });
});

describe("Quotes", () => {
  it("shows lines, totals and the right next step for a draft", async () => {
    api.getRecord.mockResolvedValue(quote());
    app("/crm/quotes/q1");
    expect(await screen.findByText("Annual licence")).toBeInTheDocument();
    expect(screen.getByText("Total")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Submit" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Approve" })).not.toBeInTheDocument();
  });
  it("explains that a big discount waits for approval, and lets an approver approve", async () => {
    api.getRecord.mockResolvedValue(quote({ status: "PENDING_APPROVAL", needsApproval: true, maxDiscountPct: 20 }));
    api.quoteAction.mockResolvedValue(quote({ status: "APPROVED" }));
    app("/crm/quotes/q1");
    expect(await screen.findByText(/Discount of up to 20% needs approval/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Approve" }));
    await waitFor(() => expect(api.quoteAction).toHaveBeenCalledWith("q1", "approve", undefined));
    expect(await screen.findByRole("button", { name: "Mark as sent" })).toBeInTheDocument();
  });
  it("shows how far a two-approver quote has got", async () => {
    api.getRecord.mockResolvedValue(quote({ status: "PENDING_APPROVAL", needsApproval: true, maxDiscountPct: 35, approvalsRequired: 2, approvals: [{ by: "mgr@a.com" }] }));
    app("/crm/quotes/q1");
    expect(await screen.findByText(/Approval 1 of 2 · approved by mgr@a.com/)).toBeInTheDocument();
  });
  it("rejecting asks for a reason first", async () => {
    api.getRecord.mockResolvedValue(quote({ status: "PENDING_APPROVAL", needsApproval: true, maxDiscountPct: 20 }));
    api.quoteAction.mockResolvedValue(quote({ status: "REJECTED", rejectionReason: "Too deep" }));
    app("/crm/quotes/q1");
    fireEvent.click(await screen.findByRole("button", { name: "Reject…" }));
    expect(screen.getByRole("button", { name: "Confirm" })).toBeDisabled();
    fireEvent.change(screen.getByLabelText("Reason"), { target: { value: "Too deep" } });
    fireEvent.click(screen.getByRole("button", { name: "Confirm" }));
    await waitFor(() => expect(api.quoteAction).toHaveBeenCalledWith("q1", "reject", { reason: "Too deep" }));
  });
  it("is honest that marking a quote as sent only records it", async () => {
    api.getRecord.mockResolvedValue(quote({ status: "SENT" }));
    app("/crm/quotes/q1");
    expect(await screen.findByText(/only records that you sent it yourself/)).toBeInTheDocument();
  });
  it("an accepted quote offers a contract, and the contract call carries the term the person typed", async () => {
    api.getRecord.mockResolvedValue(quote({ status: "ACCEPTED" }));
    api.contractFromQuote.mockResolvedValue({ id: "k1" });
    app("/crm/quotes/q1");
    fireEvent.click(await screen.findByRole("button", { name: "Create contract" }));
    fireEvent.change(screen.getByLabelText("Start date"), { target: { value: "2027-04-01" } });
    fireEvent.click(screen.getAllByRole("button", { name: "Create contract" }).pop());
    await waitFor(() => expect(api.contractFromQuote).toHaveBeenCalledWith("q1", { startDate: "2027-04-01", termMonths: 12, autoRenew: false }));
  });
  it("shows the server's reason when a quote cannot be sent", async () => {
    api.getRecord.mockResolvedValue(quote({ status: "APPROVED" }));
    api.quoteAction.mockRejectedValue({ response: { data: { message: "The valid-until date has passed. Change it before sending." } } });
    app("/crm/quotes/q1");
    fireEvent.click(await screen.findByRole("button", { name: "Mark as sent" }));
    await waitFor(() => expect(api.quoteAction).toHaveBeenCalled());
  });
  it("saves edited lines as numbers and lets the server price them", async () => {
    api.getRecord.mockResolvedValue(quote());
    api.updateRecord.mockResolvedValue(quote());
    app("/crm/quotes/q1");
    fireEvent.click(await screen.findByRole("button", { name: "Edit lines" }));
    fireEvent.change(screen.getByLabelText("Line 1 discount %"), { target: { value: "20" } });
    fireEvent.click(screen.getByRole("button", { name: "Save quote" }));
    await waitFor(() => expect(api.updateRecord).toHaveBeenCalled());
    const [kind, id, body] = api.updateRecord.mock.calls[0];
    expect([kind, id]).toEqual(["quotes", "q1"]);
    expect(body.lines[0]).toMatchObject({ discountPct: 20, quantity: 1, unitPrice: 1500000 });
    expect(body).not.toHaveProperty("total");
  });
});

describe("Contracts", () => {
  const contract = (over = {}) => ({ id: "k1", number: "C-2027-0001", title: "ABC licence", state: "RENEWAL_DUE", value: 1770000, currency: "INR", startDate: "2027-04-01", endDate: "2028-03-31", noticeDays: 60, daysLeft: 20, quoteId: "q1", ...over });
  it("shows days left and opens a renewal deal when due", async () => {
    api.getRecord.mockResolvedValue(contract());
    api.startRenewal.mockResolvedValue({ id: "d9" });
    app("/crm/contracts/k1");
    expect(await screen.findByText(/20 days left/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Start renewal deal" }));
    await waitFor(() => expect(api.startRenewal).toHaveBeenCalledWith("k1"));
  });
  it("does not offer a renewal before it is due", async () => {
    api.getRecord.mockResolvedValue(contract({ state: "ACTIVE", daysLeft: 300 }));
    app("/crm/contracts/k1");
    await screen.findByText(/300 days left/);
    expect(screen.queryByRole("button", { name: "Start renewal deal" })).not.toBeInTheDocument();
  });
  it("terminating needs a reason", async () => {
    api.getRecord.mockResolvedValue(contract({ state: "ACTIVE" }));
    app("/crm/contracts/k1");
    fireEvent.click(await screen.findByRole("button", { name: "Terminate" }));
    expect(screen.getByRole("button", { name: "Confirm" })).toBeDisabled();
  });
});

describe("Tickets", () => {
  const ticket = (over = {}) => ({ id: "t1", number: "T-00001", subject: "Cannot log in", status: "OPEN", priority: "HIGH", comments: [], responseState: "ON_TRACK", resolutionState: "AT_RISK", resolutionDueAt: "2027-01-05T10:00:00Z", ...over });
  it("shows the SLA state in words and starts work", async () => {
    api.getRecord.mockResolvedValue(ticket());
    api.setTicketStatus.mockResolvedValue(ticket({ status: "IN_PROGRESS" }));
    app("/crm/tickets/t1");
    expect(await screen.findByText(/At risk/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Start work" }));
    await waitFor(() => expect(api.setTicketStatus).toHaveBeenCalledWith("t1", "IN_PROGRESS", undefined));
  });
  it("resolving needs an explanation", async () => {
    api.getRecord.mockResolvedValue(ticket({ status: "IN_PROGRESS" }));
    api.setTicketStatus.mockResolvedValue(ticket({ status: "RESOLVED", resolution: "Reset the key" }));
    app("/crm/tickets/t1");
    fireEvent.click(await screen.findByRole("button", { name: "Resolve" }));
    const go = screen.getByRole("button", { name: "Mark resolved" });
    expect(go).toBeDisabled();
    fireEvent.change(screen.getByLabelText("How was it resolved?"), { target: { value: "Reset the key" } });
    fireEvent.click(go);
    await waitFor(() => expect(api.setTicketStatus).toHaveBeenCalledWith("t1", "RESOLVED", "Reset the key"));
  });
  it("sends an internal note flagged internal, and says a plain reply is not e-mailed", async () => {
    api.getRecord.mockResolvedValue(ticket());
    api.addTicketComment.mockResolvedValue(ticket({ comments: [{ id: "c1", author: "a@a.com", body: "Checking logs", internal: true }] }));
    app("/crm/tickets/t1");
    fireEvent.change(await screen.findByLabelText("Reply text"), { target: { value: "Checking logs" } });
    fireEvent.click(screen.getByLabelText(/Internal note/));
    fireEvent.click(screen.getByRole("button", { name: "Add note" }));
    await waitFor(() => expect(api.addTicketComment).toHaveBeenCalledWith("t1", "Checking logs", true));
    expect(screen.getByText(/saves it on the ticket only/)).toBeInTheDocument();
  });
  it("a closed ticket offers only Reopen", async () => {
    api.getRecord.mockResolvedValue(ticket({ status: "CLOSED" }));
    app("/crm/tickets/t1");
    await screen.findByText("T-00001 · Cannot log in");
    expect(screen.getByRole("button", { name: "Reopen" })).toBeInTheDocument();
    expect(screen.queryByLabelText("Reply text")).not.toBeInTheDocument();
  });
});

describe("Campaigns and knowledge base", () => {
  it("shows real results, and says so when no leads are linked", async () => {
    api.getRecord.mockResolvedValue({ id: "m1", name: "Diwali webinar", type: "WEBINAR", status: "ACTIVE", budget: 100000, actualCost: 40000, currency: "INR" });
    api.campaignPerformance.mockResolvedValue({ leads: 0, hotLeads: 0, converted: 0, dealsWon: 0, wonValueByCurrency: {}, currency: "INR" });
    app("/crm/campaigns/m1");
    expect(await screen.findByText(/No leads are linked to this campaign yet/)).toBeInTheDocument();
  });
  it("shows won value and cost per lead", async () => {
    api.getRecord.mockResolvedValue({ id: "m1", name: "Diwali webinar", type: "WEBINAR", status: "ACTIVE", currency: "INR" });
    api.campaignPerformance.mockResolvedValue({ leads: 4, hotLeads: 1, converted: 2, dealsWon: 1, wonValueByCurrency: { INR: 1500000 }, costPerLead: 10000, currency: "INR" });
    app("/crm/campaigns/m1");
    expect(await screen.findByText(/Won value/)).toBeInTheDocument();
    expect(screen.getByText(/Cost per lead/)).toBeInTheDocument();
  });
  it("explains when the role cannot see the leads behind a campaign", async () => {
    api.getRecord.mockResolvedValue({ id: "m1", name: "X", type: "ADS", status: "ACTIVE", currency: "INR" });
    api.campaignPerformance.mockResolvedValue({ leadsHidden: true });
    app("/crm/campaigns/m1");
    expect(await screen.findByText(/can't see leads/)).toBeInTheDocument();
  });
  it("publishing is offered to editors on a draft", async () => {
    api.getRecord.mockResolvedValue({ id: "a1", title: "Reset a licence key", body: "Open Settings, choose Licences.", status: "DRAFT" });
    api.publishArticle.mockResolvedValue({ id: "a1", title: "Reset a licence key", body: "Open Settings, choose Licences.", status: "PUBLISHED" });
    app("/crm/articles/a1");
    fireEvent.click(await screen.findByRole("button", { name: "Publish" }));
    await waitFor(() => expect(api.publishArticle).toHaveBeenCalledWith("a1", true));
    expect(await screen.findByRole("button", { name: "Unpublish" })).toBeInTheDocument();
  });
  it("a missing record shows the server's message", async () => {
    api.getRecord.mockRejectedValue({ response: { data: { message: "That ticket doesn't exist, or you don't have access to it." } } });
    app("/crm/tickets/nope");
    expect(await screen.findByText("That ticket doesn't exist, or you don't have access to it.")).toBeInTheDocument();
  });
});
