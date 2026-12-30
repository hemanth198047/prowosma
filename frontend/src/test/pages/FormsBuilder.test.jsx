import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent, within } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";

const api = vi.hoisted(() => ({ frmMe: vi.fn(), frmList: vi.fn(), frmTemplates: vi.fn(), frmSave: vi.fn(), frmAction: vi.fn(), frmResponses: vi.fn(), frmAnalytics: vi.fn(), frmDecide: vi.fn(), frmConvert: vi.fn(), frmExport: vi.fn(), frmOpenFile: vi.fn() }));
vi.mock("../../api/ops", () => api);
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import FormsPage from "../../pages/FormsPage";
import FormRunner from "../../components/FormRunner";

const FORM = { id: "f1", title: "Contact", status: "DRAFT", visibility: "PUBLIC", responses: 0, pages: [
  { title: "One", fields: [{ id: "a", type: "TEXT", label: "Alpha" }, { id: "b", type: "TEXT", label: "Beta" }, { id: "c", type: "EMAIL", label: "Mail", mapTo: "EMAIL" }], branches: [{ field: "a", op: "EQ", value: "x", goto: 2 }] },
  { title: "Two", fields: [{ id: "d", type: "TEXT", label: "Delta" }], branches: [] }, { title: "Three", fields: [], branches: [] }] };

beforeEach(() => {
  vi.clearAllMocks();
  api.frmMe.mockResolvedValue({ manager: true }); api.frmList.mockResolvedValue([FORM]); api.frmTemplates.mockResolvedValue([]); api.frmSave.mockResolvedValue({}); api.frmResponses.mockResolvedValue([]); api.frmAnalytics.mockResolvedValue({ responses: 0, questions: [] });
});
const open = async () => { render(<MemoryRouter><FormsPage /></MemoryRouter>); fireEvent.click(await screen.findByRole("button", { name: "Edit" })); return screen.findByLabelText("Questions"); };
const labels = () => within(screen.getByLabelText("Questions")).getAllByRole("listitem").map((li) => li.querySelector("strong").textContent);

describe("Form builder", () => {
  it("reorders questions by dragging and by the arrow buttons, and saves them in that order", async () => {
    await open();
    expect(labels()).toEqual(["Alpha", "Beta", "Mail"]);
    const items = within(screen.getByLabelText("Questions")).getAllByRole("listitem");
    fireEvent.dragStart(items[0]); fireEvent.dragOver(items[2]); fireEvent.drop(items[2]);
    expect(labels()).toEqual(["Beta", "Mail", "Alpha"]);
    fireEvent.click(screen.getByRole("button", { name: "Move Alpha up" }));
    expect(labels()).toEqual(["Beta", "Alpha", "Mail"]);
    fireEvent.click(screen.getByRole("button", { name: "Save form" }));
    await waitFor(() => expect(api.frmSave).toHaveBeenCalled());
    expect(api.frmSave.mock.calls[0][1].pages[0].fields.map((f) => f.id)).toEqual(["b", "a", "c"]);
  });

  it("moves a page and keeps its branches pointing at the same pages", async () => {
    await open();
    fireEvent.click(screen.getByRole("button", { name: "Move page 3 earlier" }));   // Three now sits second: the branch that went to page index 2 (Three) now goes to index 1
    fireEvent.click(screen.getByRole("button", { name: "Save form" }));
    await waitFor(() => expect(api.frmSave).toHaveBeenCalled());
    const pages = api.frmSave.mock.calls[0][1].pages;
    expect(pages.map((p) => p.title)).toEqual(["One", "Three", "Two"]);
    expect(pages[0].branches[0].goto).toBe(1);
  });

  it("saves consent, receipt and automatic creation settings", async () => {
    await open();
    fireEvent.click(screen.getByLabelText("Ask people to agree before they submit"));
    fireEvent.change(screen.getByLabelText("Statement they agree to"), { target: { value: "I agree to be contacted." } });
    fireEvent.click(screen.getByLabelText("E-mail a receipt to the person"));
    fireEvent.change(screen.getByLabelText("Send it to this e-mail question"), { target: { value: "c" } });
    fireEvent.click(screen.getByLabelText("Turn on automatic creation for this form"));
    fireEvent.change(screen.getByLabelText("Create a"), { target: { value: "LEAD" } });
    fireEvent.click(screen.getByRole("button", { name: "Create from now on" }));
    fireEvent.click(screen.getByRole("button", { name: "Save form" }));
    await waitFor(() => expect(api.frmSave).toHaveBeenCalled());
    const b = api.frmSave.mock.calls[0][1];
    expect(b.consent).toEqual({ required: true, text: "I agree to be contacted." });
    expect(b.receipt).toEqual(expect.objectContaining({ enabled: true, emailField: "c" }));
    expect(b.autoConvert).toEqual({ enabled: true, rules: [{ target: "LEAD" }] });
  });

  it("shows triage responses with approve, and only opens files that were scanned clean", async () => {
    api.frmResponses.mockResolvedValue([{ id: "r1", status: "TRIAGE", createdAt: "2026-12-30", answers: { cv: { uploadId: "u1", name: "cv.pdf", scan: "CLEAN" }, other: { uploadId: "u2", name: "q.pdf", scan: "QUARANTINED" } }, autoErrors: ["LEAD: nope"] }]);
    render(<MemoryRouter><FormsPage /></MemoryRouter>);
    fireEvent.click(await screen.findByRole("button", { name: "Responses" }));
    expect(await screen.findByText("Waiting in triage")).toBeTruthy();
    expect(screen.getByText(/could not: LEAD: nope/)).toBeTruthy();
    expect(screen.getByRole("button", { name: "Open q.pdf" }).disabled).toBe(true);
    fireEvent.click(screen.getByRole("button", { name: "Open cv.pdf" }));
    await waitFor(() => expect(api.frmOpenFile).toHaveBeenCalledWith("r1", "u1", "cv.pdf"));
    fireEvent.click(screen.getByRole("button", { name: "Approve" }));
    await waitFor(() => expect(api.frmDecide).toHaveBeenCalledWith("r1", "approve"));
  });
});

describe("FormRunner", () => {
  const form = { title: "T", consent: "I agree.", pages: [{ fields: [{ id: "cv", type: "FILE", label: "CV" }], branches: [] }] };
  it("won't submit without consent, uploads a file and sends its id", async () => {
    const onSubmit = vi.fn().mockResolvedValue({ message: "ok" }); const onUpload = vi.fn().mockResolvedValue({ uploadId: "u9", name: "cv.pdf" });
    render(<FormRunner form={form} onSubmit={onSubmit} onUpload={onUpload} />);
    const file = new File(["%PDF-1.4"], "cv.pdf", { type: "application/pdf" });
    fireEvent.change(screen.getByLabelText("CV"), { target: { files: [file] } });
    expect(await screen.findByText(/Uploaded: cv.pdf/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Submit" }));
    expect((await screen.findByRole("alert")).textContent).toContain("agree");
    expect(onSubmit).not.toHaveBeenCalled();
    fireEvent.click(screen.getByLabelText("I agree."));
    fireEvent.click(screen.getByRole("button", { name: "Submit" }));
    await waitFor(() => expect(onSubmit).toHaveBeenCalledWith({ cv: "u9" }, "", { consent: true }));
  });
});
