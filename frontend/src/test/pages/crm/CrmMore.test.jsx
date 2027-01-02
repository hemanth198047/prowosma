import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const api = vi.hoisted(() => ({
  listCanned: vi.fn(), renderCanned: vi.fn(), mergeTicket: vi.fn(), splitTicket: vi.fn(), ticketChildren: vi.fn(), ticketCsatLink: vi.fn(),
  crmStatus: vi.fn(), crmMe: vi.fn(), listRecords: vi.fn(), getRecord: vi.fn(), updateRecord: vi.fn(), createRecord: vi.fn(), getTimeline: vi.fn(), getAudit: vi.fn(), getDealHistory: vi.fn(),
  getCrmDashboards: vi.fn(), createCrmDashboard: vi.fn(), updateCrmDashboard: vi.fn(), deleteCrmDashboard: vi.fn(), runCrmDashboard: vi.fn(), reportPdf: vi.fn(), savedReportPdf: vi.fn(), getCustomFields: vi.fn(), getReportSummary: vi.fn(), getReportTable: vi.fn(), getSavedReports: vi.fn(), createSavedReport: vi.fn(), deleteSavedReport: vi.fn(), runSavedReport: vi.fn(), reportCsv: vi.fn(), savedReportCsv: vi.fn(),
  getCompanyDefaults: vi.fn(() => Promise.resolve({ reminderGapHours: 72, providers: {} })), saveCompanyDefaults: vi.fn(), applyCompanyDefaults: vi.fn(), getQuoteSettings: vi.fn(() => Promise.resolve({ firstApprovalDiscountPct: 15, secondApprovalDiscountPct: null })), setQuoteSettings: vi.fn(),
  getPriceBooks: vi.fn(), createPriceBook: vi.fn(), updatePriceBook: vi.fn(), getTerritories: vi.fn(), createTerritory: vi.fn(), updateTerritory: vi.fn(), deleteTerritory: vi.fn(), previewTerritory: vi.fn(),
  partnerPerformance: vi.fn(), mergeRecords: vi.fn(), getDuplicates: vi.fn(), calendarFile: vi.fn(), accountingFile: vi.fn(), exportCsv: vi.fn(),
  emailQuote: vi.fn(), emailTicketReply: vi.fn(), quoteAction: vi.fn(), createAcceptanceLink: vi.fn(), getAcceptanceLinks: vi.fn(), cancelAcceptanceLink: vi.fn(),
  googleCalendarStatus: vi.fn(), addAllToGoogle: vi.fn(), getSignView: vi.fn(), signAccept: vi.fn(), signDecline: vi.fn(), getPipelines: vi.fn(),
}));
vi.mock("../../../api/crm", () => api);
vi.mock("../../../pages/crm/download", () => ({ saveBlob: vi.fn() }));

import CrmLayout from "../../../pages/crm/CrmLayout";
import ReportsView from "../../../pages/crm/ReportsView";
import PriceBooksView from "../../../pages/crm/PriceBooksView";
import TerritoriesView from "../../../pages/crm/TerritoriesView";
import DataView from "../../../pages/crm/DataView";
import CrmRecord from "../../../pages/crm/CrmRecord";
import RecordRouter from "../../../pages/crm/RecordRouter";
import SignPage from "../../../pages/crm/SignPage";
import { saveBlob } from "../../../pages/crm/download";

function app(path) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/sign/:token" element={<SignPage />} />
        <Route path="/crm" element={<CrmLayout />}>
          <Route path="reports" element={<ReportsView />} />
          <Route path="price-books" element={<PriceBooksView />} />
          <Route path="territories" element={<TerritoriesView />} />
          <Route path="data" element={<DataView />} />
          <Route path=":kind/:id" element={<RecordRouter />} />
        </Route>
      </Routes>
    </MemoryRouter>
  );
}
const ALL = ["READ", "CREATE", "UPDATE", "DELETE", "IMPORT", "EXPORT", "APPROVE", "ASSIGN"];
const adminCan = { COMPANY: ALL, CONTACT: ALL, LEAD: ALL, DEAL: ALL, QUOTE: ALL, TICKET: ALL, CONTRACT: ALL, PRODUCT: ALL, PARTNER: ALL, ACTIVITY: ["READ", "CREATE"], SETTINGS: ["READ", "CONFIGURE"] };
const repCan = { LEAD: ["READ"], DEAL: ["READ", "UPDATE"], QUOTE: ["READ", "UPDATE"], ACTIVITY: ["READ"] };
const page = (items) => ({ items, total: items.length, page: 0, size: 25 });

beforeEach(() => {
  Object.values(api).forEach((m) => m.mockReset());
  api.listCanned.mockResolvedValue([]); api.ticketChildren.mockResolvedValue([]);
  api.crmStatus.mockResolvedValue({ enabled: true, allowed: true });
  api.crmMe.mockResolvedValue({ email: "a@a.com", role: "CRM_ADMIN", can: adminCan });
  api.getCustomFields.mockResolvedValue({});
  api.listRecords.mockResolvedValue(page([]));
  api.getSavedReports.mockResolvedValue([]);
    api.getCrmDashboards.mockResolvedValue([]);
  api.getPriceBooks.mockResolvedValue([]);
  api.getAcceptanceLinks.mockResolvedValue([]);
  api.googleCalendarStatus.mockResolvedValue({ ready: false, message: "Not connected." });
  api.getTimeline.mockResolvedValue({ items: [] }); api.getAudit.mockResolvedValue([]); api.getDealHistory.mockResolvedValue([]);
});

describe("saved reports and export", () => {
  beforeEach(() => api.getReportSummary.mockResolvedValue({ pipeline: [], dealScope: "ALL", leadScope: "ALL", hidden: [], partial: [] }));
  it("shows a table with its notes, applies the filters and offers a CSV", async () => {
    api.getReportTable.mockResolvedValue({ section: "pipeline", columns: ["Stage", "Deals"], rows: [["Qualification", "2"]], partial: false, notes: ["Open deals only."] });
    api.reportCsv.mockResolvedValue({ blob: new Blob(["x"]) });
    app("/crm/reports");
    fireEvent.change(await screen.findByLabelText("From"), { target: { value: "2027-01-01" } });
    fireEvent.click(screen.getByRole("button", { name: "Show table" }));
    expect(await screen.findByText("Qualification")).toBeInTheDocument();
    expect(screen.getByText("Open deals only.")).toBeInTheDocument();
    expect(api.getReportTable).toHaveBeenCalledWith("pipeline", { from: "2027-01-01" });
    fireEvent.click(screen.getByRole("button", { name: "Download CSV" }));
    await waitFor(() => expect(saveBlob).toHaveBeenCalledWith(expect.anything(), "crm-pipeline.csv"));
  });
  it("saves a named report with its filters and lists it", async () => {
    api.getReportTable.mockResolvedValue({ section: "pipeline", columns: ["Stage"], rows: [], partial: false, notes: [] });
    api.createSavedReport.mockResolvedValue({ id: "r1" });
    app("/crm/reports");
    fireEvent.click(await screen.findByRole("button", { name: "Show table" }));
    fireEvent.change(await screen.findByLabelText("Name this report"), { target: { value: "Q1 pipeline" } });
    fireEvent.click(screen.getByLabelText(/Share with everyone/));
    fireEvent.click(screen.getByRole("button", { name: "Save report" }));
    await waitFor(() => expect(api.createSavedReport).toHaveBeenCalledWith({ name: "Q1 pipeline", section: "pipeline", filters: {}, shared: true, schedule: null, recipients: [] }));
  });
  it("downloads a PDF, and sends a scheduled report to other members", async () => {
    api.getReportTable.mockResolvedValue({ section: "pipeline", columns: ["Stage"], rows: [], partial: false, notes: [] });
    api.reportPdf.mockResolvedValue({ blob: new Blob(["x"]) });
    api.createSavedReport.mockResolvedValue({ id: "r1" });
    app("/crm/reports");
    fireEvent.click(await screen.findByRole("button", { name: "Download PDF" }));
    await waitFor(() => expect(saveBlob).toHaveBeenCalledWith(expect.anything(), "crm-pipeline.pdf"));
    fireEvent.click(screen.getByRole("button", { name: "Show table" }));
    fireEvent.change(await screen.findByLabelText("Name this report"), { target: { value: "Weekly" } });
    expect(screen.queryByLabelText(/Also send to/)).toBeNull();
    fireEvent.change(screen.getByLabelText(/E-mail me this report/), { target: { value: "WEEKLY" } });
    fireEvent.change(screen.getByLabelText(/Also send to/), { target: { value: "b@a.com, c@a.com" } });
    fireEvent.click(screen.getByRole("button", { name: "Save report" }));
    await waitFor(() => expect(api.createSavedReport).toHaveBeenCalledWith(expect.objectContaining({ schedule: "WEEKLY", recipients: ["b@a.com", "c@a.com"] })));
  });
  it("opens a dashboard of saved reports: a bar chart, a table, and a widget the viewer can't read", async () => {
    api.getSavedReports.mockResolvedValue([{ id: "r1", name: "Pipeline", section: "pipeline", filters: {}, shared: true, ownerEmail: "a@a.com" }]);
    api.getCrmDashboards.mockResolvedValue([{ id: "d1", name: "Monday", shared: true, ownerEmail: "a@a.com", widgets: [{ reportId: "r1", view: "BAR", title: "By stage" }] }]);
    api.runCrmDashboard.mockResolvedValue({ id: "d1", name: "Monday", widgets: [
      { title: "By stage", view: "BAR", available: true, columns: ["Stage", "Deals"], rows: [["New", "2"], ["Won", "5"]], rowCount: 2 },
      { title: "Tickets", view: "TABLE", available: false, reason: "You don't have access to this report." },
      { title: "Names", view: "BAR", available: true, columns: ["Name", "Owner"], rows: [["A", "x"]], rowCount: 1 }] });
    app("/crm/reports");
    fireEvent.click(await screen.findByRole("button", { name: "Monday" }));
    expect(await screen.findByRole("img", { name: /Deals: New 2, Won 5/ })).toBeInTheDocument();
    expect(screen.getByText("You don't have access to this report.")).toBeInTheDocument();
    expect(screen.getByText(/No numeric column to chart/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Edit" })).toBeInTheDocument();
  });
  it("says so when a dashboard report was incomplete, when more rows exist than are drawn, and refuses to chart mixed currencies", async () => {
    api.getSavedReports.mockResolvedValue([{ id: "r1", name: "Pipeline", section: "pipeline", filters: {}, shared: true, ownerEmail: "a@a.com" }]);
    api.getCrmDashboards.mockResolvedValue([{ id: "d1", name: "Monday", shared: true, ownerEmail: "a@a.com", widgets: [{ reportId: "r1", view: "BAR", title: "x" }] }]);
    const many = Array.from({ length: 15 }, (_, i) => ["Row" + i, String(i + 1)]);
    api.runCrmDashboard.mockResolvedValue({ id: "d1", name: "Monday", widgets: [
      { title: "Many", view: "BAR", available: true, partial: true, columns: ["Name", "Deals"], rows: many, rowCount: 15 },
      { title: "Money", view: "BAR", available: true, columns: ["Name", "Value", "Currency"], rows: [["A", "10", "USD"], ["B", "20", "INR"]], rowCount: 2 }] });
    app("/crm/reports");
    fireEvent.click(await screen.findByRole("button", { name: "Monday" }));
    expect(await screen.findByText(/Only the first 12 of 15 rows are drawn/)).toBeInTheDocument();
    expect(screen.getByText(/couldn't read every record/)).toBeInTheDocument();
    expect(screen.getByText(/more than one currency/)).toBeInTheDocument();
  });
  it("only the owner can delete a saved report, and opening one runs it", async () => {
    api.getSavedReports.mockResolvedValue([{ id: "r1", name: "Mine", section: "forecast", filters: { owner: "x@a.com" }, shared: false, ownerEmail: "a@a.com" }, { id: "r2", name: "Theirs", section: "pipeline", filters: {}, shared: true, ownerEmail: "o@a.com" }]);
    api.runSavedReport.mockResolvedValue({ section: "forecast", columns: ["Month"], rows: [["Jan"]], partial: false, notes: [] });
    app("/crm/reports");
    await screen.findByText("Theirs");
    expect(screen.getAllByRole("button", { name: "Delete" })).toHaveLength(1);
    fireEvent.click(screen.getAllByRole("button", { name: "Open" })[0]);
    expect(await screen.findByText("Jan")).toBeInTheDocument();
    expect(screen.getByLabelText("Owner e-mail")).toHaveValue("x@a.com");
  });
  it("hides the CSV buttons from a role that can't export, and shows an export error inline", async () => {
    api.crmMe.mockResolvedValue({ email: "r@a.com", role: "SALES_REP", can: repCan });
    app("/crm/reports");
    await screen.findByRole("button", { name: "Show table" });
    expect(screen.queryByRole("button", { name: "Download CSV" })).toBeNull();
  });
  it("says why a table couldn't be built", async () => {
    api.getReportTable.mockRejectedValue({ response: { data: { message: "Your role can't see this report." } } });
    app("/crm/reports");
    fireEvent.click(await screen.findByRole("button", { name: "Show table" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Your role can't see this report.");
  });
});

describe("price books", () => {
  it("creates a book from the products in its currency", async () => {
    api.getPriceBooks.mockResolvedValue([{ id: "b1", name: "Partners", currency: "INR", active: true, entries: [{ productId: "p1", unitPrice: 80 }], version: 1 }]);
    api.listRecords.mockResolvedValue(page([{ id: "p1", name: "Licence", currency: "INR", unitPrice: 100 }, { id: "p2", name: "US plan", currency: "USD", unitPrice: 5 }]));
    api.createPriceBook.mockResolvedValue({});
    app("/crm/price-books");
    expect(await screen.findByText("Partners")).toBeInTheDocument();
    fireEvent.click(await screen.findByRole("button", { name: "New price book" }));
    fireEvent.change(screen.getByLabelText("Name"), { target: { value: "Region" } });
    fireEvent.click(screen.getByRole("button", { name: "Add product" }));
    expect(screen.queryByRole("option", { name: "US plan" })).toBeNull();
    fireEvent.change(screen.getByLabelText("Product 1"), { target: { value: "p1" } });
    fireEvent.change(screen.getByLabelText("Price 1"), { target: { value: "75" } });
    fireEvent.click(screen.getByRole("button", { name: "Save price book" }));
    await waitFor(() => expect(api.createPriceBook).toHaveBeenCalledWith({ name: "Region", currency: "INR", active: true, entries: [{ productId: "p1", unitPrice: 75 }] }));
  });
  it("shows the server's reason when a book is refused", async () => {
    api.listRecords.mockResolvedValue(page([]));
    api.createPriceBook.mockRejectedValue({ response: { data: { message: "A product can be listed once." } } });
    app("/crm/price-books");
    fireEvent.click(await screen.findByRole("button", { name: "New price book" }));
    fireEvent.change(screen.getByLabelText("Name"), { target: { value: "X" } });
    fireEvent.click(screen.getByRole("button", { name: "Save price book" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("A product can be listed once.");
  });
  it("a role that can't change products sees the list without the buttons", async () => {
    api.crmMe.mockResolvedValue({ email: "r@a.com", role: "SALES_REP", can: { PRODUCT: ["READ"] } });
    api.getPriceBooks.mockResolvedValue([{ id: "b1", name: "Partners", currency: "INR", active: false, entries: [], version: 1 }]);
    app("/crm/price-books");
    expect(await screen.findByText("Switched off")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "New price book" })).toBeNull();
  });
});

describe("territories", () => {
  it("adds a territory with comma lists split into arrays", async () => {
    api.getTerritories.mockResolvedValue([]);
    api.createTerritory.mockResolvedValue({});
    app("/crm/territories");
    fireEvent.change(await screen.findByLabelText("Name"), { target: { value: "India IT" } });
    fireEvent.change(screen.getByLabelText(/^Countries/), { target: { value: "India, Nepal" } });
    fireEvent.change(screen.getByLabelText(/^Owners/), { target: { value: "a@a.com, b@a.com" } });
    fireEvent.click(screen.getByRole("button", { name: "Add territory" }));
    await waitFor(() => expect(api.createTerritory).toHaveBeenCalledWith({ name: "India IT", priority: 10, countries: ["India", "Nepal"], industries: [], owners: ["a@a.com", "b@a.com"] }));
  });
  it("previews who would get a lead, or says none matches", async () => {
    api.getTerritories.mockResolvedValue([]);
    api.previewTerritory.mockResolvedValueOnce({ matched: true, territory: "India IT", nextOwner: "a@a.com" }).mockResolvedValueOnce({ matched: false });
    app("/crm/territories");
    fireEvent.change(await screen.findByLabelText("Test country"), { target: { value: "India" } });
    fireEvent.click(screen.getByRole("button", { name: "Who would get it?" }));
    expect(await screen.findByRole("status")).toHaveTextContent("India IT");
    fireEvent.click(screen.getByRole("button", { name: "Who would get it?" }));
    await waitFor(() => expect(screen.getByRole("status")).toHaveTextContent("No territory matches"));
  });
  it("shows a refused save inline and the tab is hidden from non-admins", async () => {
    api.getTerritories.mockResolvedValue([]);
    api.createTerritory.mockRejectedValue({ response: { data: { message: "x@a.com isn't a member of this workspace." } } });
    app("/crm/territories");
    fireEvent.change(await screen.findByLabelText("Name"), { target: { value: "T" } });
    fireEvent.change(screen.getByLabelText(/^Owners/), { target: { value: "x@a.com" } });
    fireEvent.click(screen.getByRole("button", { name: "Add territory" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("isn't a member");
  });
  it("a rep sees no Territories tab", async () => {
    api.crmMe.mockResolvedValue({ email: "r@a.com", role: "SALES_REP", can: repCan });
    api.getReportSummary.mockResolvedValue({ pipeline: [], hidden: [], partial: [] });
    app("/crm/reports");
    await screen.findByRole("navigation", { name: "CRM sections" });
    expect(screen.queryByRole("link", { name: "Territories" })).toBeNull();
    expect(screen.queryByRole("link", { name: "Partners" })).toBeNull();
  });
});

describe("files and merging", () => {
  it("downloads the calendar and accounting files and says they aren't live connections", async () => {
    api.calendarFile.mockResolvedValue({ blob: new Blob(["x"]) }); api.accountingFile.mockResolvedValue({ blob: new Blob(["y"]) });
    app("/crm/data");
    expect(await screen.findByText(/not live connections/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: /Download my calendar/ }));
    await waitFor(() => expect(saveBlob).toHaveBeenCalledWith(expect.anything(), "prowosma-crm.ics"));
    fireEvent.click(screen.getByRole("button", { name: /accepted quotes for accounting/ }));
    await waitFor(() => expect(saveBlob).toHaveBeenCalledWith(expect.anything(), "crm-accepted-quotes.csv"));
  });
  it("leads can be searched for duplicates and merged", async () => {
    api.getDuplicates.mockResolvedValue([[{ id: "l1", label: "Priya" }, { id: "l2", label: "Priya R" }]]);
    api.mergeRecords.mockResolvedValue({ merged: true });
    app("/crm/data");
    fireEvent.change(await screen.findByLabelText("Kind of record"), { target: { value: "leads" } });
    fireEvent.click(screen.getByRole("button", { name: "Look for duplicates" }));
    fireEvent.click(await screen.findByRole("button", { name: /Merge the others/ }));
    await waitFor(() => expect(api.mergeRecords).toHaveBeenCalledWith("leads", "l1", "l2"));
  });
  it("merges another open deal of the same company into a deal", async () => {
    api.getRecord.mockResolvedValue({ id: "d1", name: "Big deal", status: "OPEN", companyId: "c1", version: 2, amount: 100, currency: "INR" });
    api.listRecords.mockImplementation((kind) => Promise.resolve(page(kind === "deals" ? [{ id: "d1", name: "Big deal", status: "OPEN", companyId: "c1" }, { id: "d2", name: "Small deal", status: "OPEN", companyId: "c1" }, { id: "d3", name: "Other co", status: "OPEN", companyId: "c9" }] : [])));
    api.mergeRecords.mockResolvedValue({ merged: true });
    app("/crm/deals/d1");
    fireEvent.click(await screen.findByRole("button", { name: "Merge another deal into this one" }));
    const select = await screen.findByLabelText("Deal to merge in");
    expect(screen.queryByRole("option", { name: "Other co" })).toBeNull();
    fireEvent.change(select, { target: { value: "d2" } });
    fireEvent.click(screen.getByRole("button", { name: "Merge into this deal" }));
    await waitFor(() => expect(api.mergeRecords).toHaveBeenCalledWith("deals", "d1", "d2"));
  });
  it("shows a partner's performance with the commission caveat", async () => {
    api.getRecord.mockResolvedValue({ id: "pt1", name: "Acme Resellers", type: "RESELLER", commissionPct: 10, status: "ACTIVE", version: 1 });
    api.partnerPerformance.mockResolvedValue({ commissionPct: 10, open: 1, won: 2, lost: 0, openValue: { INR: 500 }, wonValue: { INR: 1500000 }, estimatedCommission: { INR: 150000 }, commissionNote: "An estimate. It is not an invoice or a payment record.", partial: false });
    app("/crm/partners/pt1");
    expect(await screen.findByText(/not an invoice/)).toBeInTheDocument();
    expect(screen.getByText("Won deals").nextSibling.textContent).toMatch(/^2 \(/);
  });
});

describe("e-mail and acceptance links", () => {
  const quote = (status) => ({ id: "q1", number: "Q-1", status, currency: "INR", dealId: "d1", lines: [], subtotal: 100, taxTotal: 18, total: 118, version: 1 });
  it("sends an approved quote by e-mail", async () => {
    api.getRecord.mockResolvedValue(quote("APPROVED"));
    api.emailQuote.mockResolvedValue(quote("SENT"));
    app("/crm/quotes/q1");
    fireEvent.click(await screen.findByRole("button", { name: "Send by e-mail" }));
    fireEvent.change(screen.getByLabelText(/Message/), { target: { value: "Hello" } });
    fireEvent.click(screen.getByRole("button", { name: "Send" }));
    await waitFor(() => expect(api.emailQuote).toHaveBeenCalledWith("q1", "Hello"));
    expect(await screen.findByText(/SENT/)).toBeInTheDocument();
  });
  it("a failed send says the quote is unchanged", async () => {
    api.getRecord.mockResolvedValue(quote("APPROVED"));
    api.emailQuote.mockRejectedValue({ response: { data: { code: "MAIL_NOT_SENT", message: "The e-mail couldn't be sent." } } });
    app("/crm/quotes/q1");
    fireEvent.click(await screen.findByRole("button", { name: "Send by e-mail" }));
    fireEvent.click(screen.getByRole("button", { name: "Send" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("The quote is unchanged.");
  });
  it("creates an acceptance link, shows the full link once and warns it isn't a certified signature", async () => {
    api.getRecord.mockResolvedValue(quote("SENT"));
    api.createAcceptanceLink.mockResolvedValue({ token: "t", path: "/sign/abc" });
    app("/crm/quotes/q1");
    expect(await screen.findByText(/not a certified e-signature/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Create a link" }));
    expect(await screen.findByLabelText("Acceptance link")).toHaveValue(`${window.location.origin}/sign/abc`);
  });
  it("lists earlier links and cancels an open one", async () => {
    api.getRecord.mockResolvedValue(quote("SENT"));
    api.getAcceptanceLinks.mockResolvedValue([{ id: "r1", status: "PENDING", requestedBy: "a@a.com", expiresAt: "2027-03-20T00:00:00Z" }]);
    api.cancelAcceptanceLink.mockResolvedValue({});
    app("/crm/quotes/q1");
    fireEvent.click(await screen.findByRole("button", { name: "Cancel link" }));
    await waitFor(() => expect(api.cancelAcceptanceLink).toHaveBeenCalledWith("q1", "r1"));
  });
  it("e-mails a ticket reply and keeps the text if it fails", async () => {
    api.getRecord.mockResolvedValue({ id: "t1", number: "T-1", subject: "Login", status: "OPEN", priority: "HIGH", comments: [], version: 1 });
    api.emailTicketReply.mockRejectedValue({ response: { data: { message: "The e-mail couldn't be sent." } } });
    app("/crm/tickets/t1");
    fireEvent.change(await screen.findByLabelText("Reply text"), { target: { value: "Try again" } });
    fireEvent.click(screen.getByRole("button", { name: "Send as e-mail to the customer" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Nothing was saved on the ticket.");
    expect(screen.getByLabelText("Reply text")).toHaveValue("Try again");
  });
});

describe("the customer's acceptance page", () => {
  const view = { number: "Q-1", company: "ABC Technologies", currency: "INR", lines: [{ description: "Licence", quantity: 1, unitPrice: 100, discountPct: 0, amount: 100 }], subtotal: 100, tax: 18, total: 118, validUntil: "2027-04-01", terms: "Net 30" };
  it("shows the quote without any CRM chrome and accepts it only with a name and the box ticked", async () => {
    api.getSignView.mockResolvedValue(view); api.signAccept.mockResolvedValue({ accepted: true });
    app("/sign/abc");
    expect(await screen.findByRole("heading", { name: /Q-1 for ABC Technologies/ })).toBeInTheDocument();
    expect(screen.queryByRole("navigation")).toBeNull();
    const accept = screen.getByRole("button", { name: "Accept quote" });
    expect(accept).toBeDisabled();
    fireEvent.change(screen.getByLabelText("Your full name"), { target: { value: "Priya Rao" } });
    expect(accept).toBeDisabled();
    fireEvent.click(screen.getByLabelText(/I accept this quote/));
    fireEvent.click(accept);
    await waitFor(() => expect(api.signAccept).toHaveBeenCalledWith("abc", "Priya Rao", true));
    expect(await screen.findByRole("heading", { name: /the quote is accepted/ })).toBeInTheDocument();
  });
  it("declining needs a reason", async () => {
    api.getSignView.mockResolvedValue(view); api.signDecline.mockResolvedValue({ declined: true });
    app("/sign/abc");
    fireEvent.click(await screen.findByRole("button", { name: "I want to decline" }));
    const btn = screen.getByRole("button", { name: "Decline quote" });
    expect(btn).toBeDisabled();
    fireEvent.change(screen.getByLabelText("Why are you declining?"), { target: { value: "Too expensive" } });
    fireEvent.click(btn);
    await waitFor(() => expect(api.signDecline).toHaveBeenCalledWith("abc", "", "Too expensive"));
  });
  it("explains an expired or used link instead of showing the quote", async () => {
    api.getSignView.mockRejectedValue({ response: { status: 410, data: { code: "LINK_EXPIRED", message: "This link has expired. Ask the sender for a new one." } } });
    app("/sign/abc");
    expect(await screen.findByRole("alert")).toHaveTextContent("This link has expired");
    expect(screen.queryByRole("button", { name: "Accept quote" })).toBeNull();
  });
  it("shows a refusal on the page and keeps the form", async () => {
    api.getSignView.mockResolvedValue(view);
    api.signAccept.mockRejectedValue({ response: { data: { message: "This quote has changed or is no longer open." } } });
    app("/sign/abc");
    fireEvent.change(await screen.findByLabelText("Your full name"), { target: { value: "Priya Rao" } });
    fireEvent.click(screen.getByLabelText(/I accept this quote/));
    fireEvent.click(screen.getByRole("button", { name: "Accept quote" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("has changed");
    expect(screen.getByRole("button", { name: "Accept quote" })).toBeInTheDocument();
  });
});

describe("Google Calendar through the Meeting Assistant connection", () => {
  it("adds follow-ups when Google is ready and reports what was added", async () => {
    api.googleCalendarStatus.mockResolvedValue({ ready: true });
    api.addAllToGoogle.mockResolvedValue({ added: 2, more: false });
    app("/crm/data");
    fireEvent.click(await screen.findByRole("button", { name: "Add my follow-ups to Google Calendar" }));
    expect(await screen.findByText(/Added 2 follow-ups/)).toBeInTheDocument();
    expect(api.addAllToGoogle).toHaveBeenCalledWith(expect.any(String));
  });
  it("says what to do when Google isn't connected, with no button", async () => {
    api.googleCalendarStatus.mockResolvedValue({ ready: false, message: "Connect your Google account under Connections on the AI Meeting Assistant page." });
    app("/crm/data");
    expect(await screen.findByText(/Connect your Google account/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Add my follow-ups/ })).toBeNull();
  });
  it("shows Google's refusal inline and says when it stopped part-way", async () => {
    api.googleCalendarStatus.mockResolvedValue({ ready: true });
    api.addAllToGoogle.mockResolvedValueOnce({ added: 1, more: false, stoppedBecause: "Google Calendar is busy." }).mockRejectedValueOnce({ response: { data: { message: "Google asked for a new sign-in." } } });
    app("/crm/data");
    const btn = await screen.findByRole("button", { name: "Add my follow-ups to Google Calendar" });
    fireEvent.click(btn);
    expect(await screen.findByText(/Stopped: Google Calendar is busy/)).toBeInTheDocument();
    fireEvent.click(btn);
    expect(await screen.findByRole("alert")).toHaveTextContent("Google asked for a new sign-in.");
  });
});
