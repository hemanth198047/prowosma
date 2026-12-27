import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent, within } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const api = vi.hoisted(() => ({
  crmStatus: vi.fn(), crmMe: vi.fn(), listRecords: vi.fn(), createRecord: vi.fn(), getRecord: vi.fn(), updateRecord: vi.fn(), getTimeline: vi.fn(), getAudit: vi.fn(), getDealHistory: vi.fn(),
  getCustomFields: vi.fn(), saveCustomFields: vi.fn(), previewImport: vi.fn(), commitImport: vi.fn(), exportCsv: vi.fn(), getDuplicates: vi.fn(), mergeRecords: vi.fn(),
  getTargets: vi.fn(), setTarget: vi.fn(), deleteTarget: vi.fn(), dealBrief: vi.fn(), leadEmailDraft: vi.fn(),
  getWebhooks: vi.fn(), createWebhook: vi.fn(), updateWebhook: vi.fn(), rotateWebhookSecret: vi.fn(), testWebhook: vi.fn(), deleteWebhook: vi.fn(), getWebhookDeliveries: vi.fn(),
}));
vi.mock("../../../api/crm", () => ({ getSurveyTrigger: () => Promise.resolve({}), saveSurveyTrigger: () => Promise.resolve({}), getSuccessPlanReport: () => Promise.resolve({}), googleCalendarStatus: () => Promise.resolve({ ready: false, message: "Not connected." }), ...api }));

import CrmLayout from "../../../pages/crm/CrmLayout";
import CrmList from "../../../pages/crm/CrmList";
import CrmRecord from "../../../pages/crm/CrmRecord";
import DataView from "../../../pages/crm/DataView";
import TargetsView from "../../../pages/crm/TargetsView";
import IntegrationsView from "../../../pages/crm/IntegrationsView";
import { cleanCustom } from "../../../pages/crm/CustomFields";

function app(path) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/crm" element={<CrmLayout />}>
          <Route path="companies" element={<CrmList kind="companies" />} />
          <Route path="data" element={<DataView />} />
          <Route path="targets" element={<TargetsView />} />
          <Route path="integrations" element={<IntegrationsView />} />
          <Route path=":kind/:id" element={<CrmRecord />} />
        </Route>
      </Routes>
    </MemoryRouter>
  );
}
const ALL = ["READ", "CREATE", "UPDATE", "DELETE", "IMPORT", "EXPORT"];
const adminCan = { COMPANY: ALL, CONTACT: ALL, LEAD: ALL, DEAL: ALL, ACTIVITY: ["READ", "CREATE"], FORECAST: ["READ", "UPDATE", "DELETE"], SETTINGS: ["READ", "CONFIGURE"] };
const file = (text, name = "people.csv") => ({ name, text: () => Promise.resolve(text) });

beforeEach(() => {
  Object.values(api).forEach((m) => m.mockReset());
  api.crmStatus.mockResolvedValue({ enabled: true, allowed: true });
  api.crmMe.mockResolvedValue({ email: "a@a.com", role: "CRM_ADMIN", can: adminCan });
  api.getCustomFields.mockResolvedValue({});
  api.listRecords.mockResolvedValue({ items: [], total: 0, page: 0, size: 25 });
});

describe("custom values", () => {
  it("keeps real types and drops blanks", () => {
    const defs = [{ key: "seats", type: "NUMBER" }, { key: "tier", type: "SELECT" }, { key: "vip", type: "BOOLEAN" }, { key: "note", type: "TEXT" }];
    expect(cleanCustom(defs, { seats: "12", tier: "", vip: false, note: "hi", ghost: "x" })).toEqual({ seats: 12, vip: false, note: "hi" });
  });
  it("the create form shows the workspace's fields and sends them with the record", async () => {
    api.getCustomFields.mockResolvedValue({ COMPANY: [{ key: "tier", label: "Tier", type: "SELECT", required: false, options: ["Gold", "Silver"] }, { key: "seats", label: "Seats", type: "NUMBER", options: [] }] });
    api.createRecord.mockResolvedValue({ id: "c1", name: "ABC" });
    app("/crm/companies");
    fireEvent.click(await screen.findByRole("button", { name: "Add company" }));
    fireEvent.change(screen.getByLabelText(/Company name/), { target: { value: "ABC" } });
    fireEvent.change(await screen.findByLabelText("Tier"), { target: { value: "Gold" } });
    fireEvent.change(screen.getByLabelText("Seats"), { target: { value: "40" } });
    fireEvent.click(screen.getByRole("button", { name: "Add" }));
    await waitFor(() => expect(api.createRecord).toHaveBeenCalledWith("companies", { name: "ABC", customFields: { tier: "Gold", seats: 40 } }, false));
  });
  it("a record shows its custom values and saves edits with its version", async () => {
    api.getCustomFields.mockResolvedValue({ COMPANY: [{ key: "tier", label: "Tier", type: "SELECT", options: ["Gold", "Silver"] }] });
    api.getRecord.mockResolvedValue({ id: "c1", name: "ABC", type: "PROSPECT", version: 3, customFields: { tier: "Gold" }, ownerEmail: "a@a.com" });
    api.getTimeline.mockResolvedValue({ items: [] }); api.getAudit.mockResolvedValue([]);
    api.updateRecord.mockResolvedValue({});
    app("/crm/companies/c1");
    const section = await screen.findByRole("region", { name: "Custom fields" });
    expect(within(section).getByText("Gold")).toBeInTheDocument();
    fireEvent.click(within(section).getByRole("button", { name: "Edit custom fields" }));
    fireEvent.change(screen.getByLabelText("Tier"), { target: { value: "Silver" } });
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(api.updateRecord).toHaveBeenCalledWith("companies", "c1", { customFields: { tier: "Silver" }, version: 3 }));
  });
  it("shows where a merged record went", async () => {
    api.getRecord.mockResolvedValue({ id: "c2", name: "ABC Tech", archived: true, mergedInto: "c1" });
    api.getTimeline.mockResolvedValue({ items: [] }); api.getAudit.mockResolvedValue([]);
    app("/crm/companies/c2");
    expect(await screen.findByRole("link", { name: "another one" })).toHaveAttribute("href", "/crm/companies/c1");
  });
});

describe("tabs", () => {
  it("shows Data only to roles that can import or export, and Integrations only to admins", async () => {
    api.crmMe.mockResolvedValue({ email: "s@a.com", role: "SUPPORT_AGENT", can: { COMPANY: ["READ"], TICKET: ["READ"] } });
    app("/crm/companies");
    await screen.findByRole("navigation", { name: "CRM sections" });
    expect(screen.queryByRole("link", { name: "Data" })).not.toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Integrations" })).not.toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Targets" })).not.toBeInTheDocument();
  });
  it("shows them to an admin", async () => {
    app("/crm/data");
    await screen.findByRole("navigation", { name: "CRM sections" });
    for (const n of ["Data", "Targets", "Integrations"]) expect(screen.getByRole("link", { name: n })).toBeInTheDocument();
  });
});

describe("Import", () => {
  it("checks the file first, explains refused rows, then imports on confirmation", async () => {
    api.previewImport.mockResolvedValue({ rows: 3, ready: 2, refused: 1, mapped: { "First Name": "firstName", Email: "email" }, ignoredColumns: ["Mood"], problems: [{ row: 3, problems: ["needs an email or a phone number"] }] });
    api.commitImport.mockResolvedValue({ created: 2, skipped: 0, failed: 1, notes: [{ row: 3, outcome: "refused", why: "needs an email or a phone number" }] });
    app("/crm/data");
    const panel = await screen.findByRole("region", { name: "Import" });
    fireEvent.change(within(panel).getByLabelText("What are you importing?"), { target: { value: "leads" } });
    fireEvent.change(within(panel).getByLabelText("CSV file"), { target: { files: [file("First Name,Email,Mood\nA,a@x.com,ok")] } });
    await waitFor(() => expect(within(panel).getByRole("button", { name: "Check file" })).toBeEnabled());
    fireEvent.click(within(panel).getByRole("button", { name: "Check file" }));
    expect(await within(panel).findByText(/Row 3: needs an email or a phone number/)).toBeInTheDocument();
    expect(within(panel).getByText(/Ignored: Mood/)).toBeInTheDocument();
    expect(api.commitImport).not.toHaveBeenCalled();
    fireEvent.click(within(panel).getByRole("button", { name: "Import 2 rows" }));
    const result = await within(panel).findByRole("status", { name: "Import result" });
    expect(result).toHaveTextContent("Added 2. Skipped 0 that already exist. Refused 1.");
    expect(api.commitImport).toHaveBeenCalledWith("leads", "First Name,Email,Mood\nA,a@x.com,ok");
  });
  it("shows the server's reason when a file can't be used", async () => {
    api.previewImport.mockRejectedValue({ response: { data: { message: "None of the column headings were recognised." } } });
    app("/crm/data");
    const panel = await screen.findByRole("region", { name: "Import" });
    fireEvent.change(within(panel).getByLabelText("CSV file"), { target: { files: [file("a,b\n1,2")] } });
    await waitFor(() => expect(within(panel).getByRole("button", { name: "Check file" })).toBeEnabled());
    fireEvent.click(within(panel).getByRole("button", { name: "Check file" }));
    expect(await within(panel).findByRole("alert")).toHaveTextContent("None of the column headings were recognised.");
  });
  it("offers only the kinds the role may import", async () => {
    api.crmMe.mockResolvedValue({ email: "r@a.com", role: "SALES_REP", can: { COMPANY: ["READ", "IMPORT"], CONTACT: ["READ", "IMPORT"], LEAD: ["READ"] } });
    app("/crm/data");
    const panel = await screen.findByRole("region", { name: "Import" });
    const options = within(within(panel).getByLabelText("What are you importing?")).getAllByRole("option").map((o) => o.textContent);
    expect(options).toEqual(["Companies", "Contacts"]);
    expect(screen.queryByRole("region", { name: "Export" })).not.toBeInTheDocument();
  });
});

describe("Export", () => {
  it("downloads the file and says when it was cut at the limit", async () => {
    URL.createObjectURL = vi.fn(() => "blob:x"); URL.revokeObjectURL = vi.fn();
    api.exportCsv.mockResolvedValue({ blob: new Blob(["a"]), rows: 5000, partial: true });
    app("/crm/data");
    fireEvent.click(await screen.findByRole("button", { name: "Export leads" }));
    expect(await screen.findByRole("status")).toHaveTextContent("5000 leads exported. The file holds the first 5,000 only");
    expect(api.exportCsv).toHaveBeenCalledWith("leads");
    expect(URL.createObjectURL).toHaveBeenCalled();
  });
  it("tells the person when the export is refused", async () => {
    api.exportCsv.mockRejectedValue({ response: { data: { message: "Your CRM role doesn't allow you to export lead records." } } });
    app("/crm/data");
    fireEvent.click(await screen.findByRole("button", { name: "Export leads" }));
    expect(await screen.findByText(/doesn't allow you to export/)).toBeInTheDocument();
  });
});

describe("Duplicates", () => {
  it("merges the others into the record the person chooses to keep", async () => {
    api.getDuplicates.mockResolvedValue([[{ id: "c1", label: "ABC Technologies" }, { id: "c2", label: "ABC Tech" }, { id: "c3", label: "A.B.C. Tech" }]]);
    api.mergeRecords.mockResolvedValue({ merged: true });
    app("/crm/data");
    const panel = await screen.findByRole("region", { name: "Duplicates" });
    fireEvent.click(within(panel).getByRole("button", { name: "Look for duplicates" }));
    fireEvent.click(await within(panel).findByLabelText(/Keep ABC Tech$/));
    fireEvent.click(within(panel).getByRole("button", { name: /Merge the others/ }));
    await waitFor(() => expect(api.mergeRecords).toHaveBeenCalledTimes(2));
    expect(api.mergeRecords).toHaveBeenCalledWith("companies", "c2", "c1");
    expect(api.mergeRecords).toHaveBeenCalledWith("companies", "c2", "c3");
  });
  it("says so when there are none, and when a merge stops half way it says nothing is lost", async () => {
    api.getDuplicates.mockResolvedValueOnce([]);
    app("/crm/data");
    const panel = await screen.findByRole("region", { name: "Duplicates" });
    fireEvent.click(within(panel).getByRole("button", { name: "Look for duplicates" }));
    expect(await within(panel).findByText("No likely duplicates found.")).toBeInTheDocument();
    api.getDuplicates.mockResolvedValue([[{ id: "c1", label: "A" }, { id: "c2", label: "B" }]]);
    api.mergeRecords.mockRejectedValue({ response: { data: { message: "boom" } } });
    fireEvent.click(within(panel).getByRole("button", { name: "Look for duplicates" }));
    fireEvent.click(await within(panel).findByRole("button", { name: /Merge the others/ }));
    expect(await screen.findByRole("alert")).toHaveTextContent("boom Nothing is lost");
  });
});

describe("Custom field setup", () => {
  it("lets an admin add a pick-one field and saves it with its options", async () => {
    api.saveCustomFields.mockImplementation((kind, defs) => Promise.resolve(defs));
    app("/crm/data");
    const panel = await screen.findByRole("region", { name: "Custom fields setup" });
    fireEvent.click(await within(panel).findByRole("button", { name: "Add field" }));
    fireEvent.change(within(panel).getByLabelText("Field key"), { target: { value: "tier" } });
    fireEvent.change(within(panel).getByLabelText("Field label"), { target: { value: "Tier" } });
    fireEvent.change(within(panel).getByLabelText("Field type"), { target: { value: "SELECT" } });
    fireEvent.change(within(panel).getByLabelText("Options"), { target: { value: "Gold, Silver" } });
    fireEvent.click(within(panel).getByRole("button", { name: "Save fields" }));
    await waitFor(() => expect(api.saveCustomFields).toHaveBeenCalledWith("COMPANY", [{ key: "tier", label: "Tier", type: "SELECT", required: false, options: ["Gold", "Silver"] }]));
  });
  it("shows the server's complaint about a bad definition", async () => {
    api.saveCustomFields.mockRejectedValue({ response: { data: { message: "\"Bad Key\" isn't a valid field key." } } });
    app("/crm/data");
    const panel = await screen.findByRole("region", { name: "Custom fields setup" });
    fireEvent.click(await within(panel).findByRole("button", { name: "Add field" }));
    fireEvent.click(within(panel).getByRole("button", { name: "Save fields" }));
    expect(await within(panel).findByRole("alert")).toHaveTextContent("valid field key");
  });
});

describe("Targets", () => {
  const data = { period: "2027-03", start: "2027-03-01", end: "2027-03-31", elapsedPct: 50, partial: false, wonDealsNotInAnyTarget: 1,
    rows: [{ id: "q1", subject: "team", currency: "INR", target: 2000000, won: 1750000, dealsWon: 2, attainmentPct: 87.5 }] };
  it("shows progress against each target and what was left out", async () => {
    api.getTargets.mockResolvedValue(data);
    app("/crm/targets");
    expect(await screen.findByText("87.5%")).toBeInTheDocument();
    expect(screen.getByText(/50% of the period has passed/)).toBeInTheDocument();
    expect(screen.getByText(/1 won deal\(s\) in this period aren't counted/)).toBeInTheDocument();
    expect(screen.getByLabelText("team progress")).toHaveAttribute("value", "87.5");
  });
  it("saves a new target for the period shown", async () => {
    api.getTargets.mockResolvedValue({ ...data, rows: [] });
    api.setTarget.mockResolvedValue({});
    app("/crm/targets");
    await screen.findByText("No targets set for this period.");
    fireEvent.change(screen.getByLabelText("Target amount"), { target: { value: "2500000" } });
    fireEvent.click(screen.getByRole("button", { name: "Save target" }));
    await waitFor(() => expect(api.setTarget).toHaveBeenCalledWith(expect.objectContaining({ subject: "team", currency: "INR", target: 2500000 })));
    expect(api.setTarget.mock.calls[0][0].period).toMatch(/^\d{4}-\d{2}$/);
  });
  it("explains a bad period instead of showing an empty table", async () => {
    api.getTargets.mockRejectedValue({ response: { data: { message: "The period is a month like 2027-03 or a quarter like 2027-Q1." } } });
    app("/crm/targets");
    expect(await screen.findByRole("alert")).toHaveTextContent("2027-Q1");
  });
  it("hides the form from roles that can't set targets", async () => {
    api.crmMe.mockResolvedValue({ email: "f@a.com", role: "FINANCE", can: { FORECAST: ["READ"] } });
    api.getTargets.mockResolvedValue(data);
    app("/crm/targets");
    await screen.findByText("87.5%");
    expect(screen.queryByRole("form", { name: "Set a target" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Remove" })).not.toBeInTheDocument();
  });
});

describe("AI drafts", () => {
  const lead = { id: "l1", displayName: "Priya Rao", companyName: "ABC", status: "QUALIFIED", ownerEmail: "a@a.com" };
  const open = async () => { api.getRecord.mockResolvedValue(lead); api.getTimeline.mockResolvedValue({ items: [] }); api.getAudit.mockResolvedValue([]); app("/crm/leads/l1"); fireEvent.click(await screen.findByRole("button", { name: "Draft a first email with AI" })); };
  it("labels the draft as AI-generated and says what is shared with the provider", async () => {
    api.leadEmailDraft.mockResolvedValue({ text: "Subject: Hello\n\nHi Priya", aiGenerated: true, label: "AI-generated draft. Check the facts before you use it." });
    await open();
    fireEvent.change(screen.getByLabelText("What should the email achieve?"), { target: { value: "book a demo" } });
    fireEvent.click(screen.getByRole("button", { name: "Write it" }));
    expect(await screen.findByLabelText("AI draft")).toHaveTextContent("Hi Priya");
    expect(screen.getByRole("note")).toHaveTextContent("AI-generated draft");
    expect(screen.getByText(/Email addresses and phone numbers are not/)).toBeInTheDocument();
    expect(api.leadEmailDraft).toHaveBeenCalledWith("l1", "book a demo");
  });
  it("says why when AI is off and offers no draft", async () => {
    api.leadEmailDraft.mockRejectedValue({ response: { data: { code: "AI_NOT_READY", message: "AI isn't available here right now.", hint: "AI is off for this workspace. An admin can turn it on in AI Settings." } } });
    await open();
    fireEvent.click(screen.getByRole("button", { name: "Write it" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("An admin can turn it on in AI Settings.");
    expect(screen.queryByLabelText("AI draft")).not.toBeInTheDocument();
  });
  it("a deal gets a brief button", async () => {
    api.getRecord.mockResolvedValue({ id: "d1", name: "ABC rollout", status: "OPEN", currency: "INR", ownerEmail: "a@a.com" });
    api.getTimeline.mockResolvedValue({ items: [] }); api.getDealHistory.mockResolvedValue([]);
    api.listRecords.mockResolvedValue({ items: [], total: 0, page: 0, size: 25 });
    api.dealBrief.mockResolvedValue({ text: "Stalled at proposal.", label: "AI-generated draft." });
    app("/crm/deals/d1");
    fireEvent.click(await screen.findByRole("button", { name: "Draft a deal brief with AI" }));
    fireEvent.click(screen.getByRole("button", { name: "Write it" }));
    expect(await screen.findByLabelText("AI draft")).toHaveTextContent("Stalled at proposal.");
  });
});

describe("Webhooks", () => {
  const hook = { id: "w1", name: "Zapier", url: "https://hooks.example.com/x", enabled: true, events: ["LEAD_CREATED"], lastDeliveryAt: null, consecutiveFailures: 0 };
  beforeEach(() => { api.getWebhooks.mockResolvedValue([hook]); api.getWebhookDeliveries.mockResolvedValue([]); });

  it("shows the secret once when a webhook is created, and never lists it", async () => {
    api.createWebhook.mockResolvedValue({ ...hook, secret: "whsec_abc123" });
    app("/crm/integrations");
    fireEvent.click(await screen.findByRole("button", { name: "Add webhook" }));
    fireEvent.change(screen.getByLabelText("Name"), { target: { value: "Zapier" } });
    fireEvent.change(screen.getByLabelText("Address (https)"), { target: { value: "https://hooks.example.com/x" } });
    fireEvent.click(screen.getByRole("button", { name: "Add" }));
    expect(await screen.findByText("whsec_abc123")).toBeInTheDocument();
    expect(screen.getByText(/won't be shown again/)).toBeInTheDocument();
    expect(api.createWebhook).toHaveBeenCalledWith({ name: "Zapier", url: "https://hooks.example.com/x", events: ["LEAD_CREATED"] });
    fireEvent.click(screen.getByRole("button", { name: "I've copied it" }));
    expect(screen.queryByText("whsec_abc123")).not.toBeInTheDocument();
  });
  it("the list never shows a secret, and a test reports what happened", async () => {
    api.testWebhook.mockResolvedValue({ status: "FAILED", message: "The receiver answered 500" });
    app("/crm/integrations");
    expect(await screen.findByText("Zapier")).toBeInTheDocument();
    expect(document.body.textContent).not.toContain("whsec_");
    fireEvent.click(screen.getByRole("button", { name: "Send test" }));
    await waitFor(() => expect(api.testWebhook).toHaveBeenCalledWith("w1"));
    expect(await screen.findByRole("alert")).toHaveTextContent("Zapier: test failed: The receiver answered 500");
  });
  it("shows the server's reason for a refused address", async () => {
    api.createWebhook.mockRejectedValue({ response: { data: { message: "Webhooks must use https." } } });
    app("/crm/integrations");
    fireEvent.click(await screen.findByRole("button", { name: "Add webhook" }));
    fireEvent.change(screen.getByLabelText("Name"), { target: { value: "x" } });
    fireEvent.change(screen.getByLabelText("Address (https)"), { target: { value: "http://x.example.com/hook" } });
    fireEvent.click(screen.getByRole("button", { name: "Add" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Webhooks must use https.");
  });
  it("lists recent deliveries with their outcome", async () => {
    api.getWebhookDeliveries.mockResolvedValue([{ id: "x1", at: "2027-03-01T10:00:00Z", event: "LEAD_CREATED", status: "FAILED", httpStatus: 500, message: "The receiver answered 500" }]);
    app("/crm/integrations");
    expect(await screen.findByText("FAILED (500)")).toBeInTheDocument();
  });
});
