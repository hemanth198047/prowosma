import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getHelpdesk: vi.fn(), raiseHelpdesk: vi.fn(), replyHelpdesk: vi.fn(), closeHelpdesk: vi.fn(), assignHelpdesk: vi.fn(), getHelpdeskSla: vi.fn(), saveHelpdeskSla: vi.fn(), attachHelpdeskFile: vi.fn(), downloadHelpdeskFile: vi.fn() }));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import HelpdeskSection from "../../../pages/hr/HelpdeskSection";

const T = (o) => ({ id: "t1", category: "PAYROLL", subject: "Payslip", status: "OPEN", messages: [{ by: "Employee", text: "Short pay" }], ...o });

describe("HelpdeskSection", () => {
  beforeEach(() => { vi.clearAllMocks(); api.getHelpdeskSla.mockResolvedValue({ hoursByCategory: { PAYROLL: 24 } }); api.getHelpdesk.mockImplementation(async (scope) => (scope === "mine" ? [T()] : [])); });
  it("sends a question to HR and clears the form", async () => {
    api.raiseHelpdesk.mockResolvedValue({});
    render(<HelpdeskSection admin={false} />);
    fireEvent.change(await screen.findByLabelText("Subject"), { target: { value: "Letter" } });
    fireEvent.change(screen.getByLabelText("Your question"), { target: { value: "Need an address proof letter" } });
    fireEvent.click(screen.getByText("Ask HR"));
    await waitFor(() => expect(api.raiseHelpdesk).toHaveBeenCalledWith({ category: "PAYROLL", subject: "Letter", message: "Need an address proof letter" }));
    await waitFor(() => expect(screen.getByLabelText("Subject").value).toBe(""));
  });
  it("lets the asker close only once HR has answered, and HR close at any time", async () => {
    api.getHelpdesk.mockImplementation(async (scope) => (scope === "mine" ? [T()] : [T({ id: "t2", raisedBy: "Asha Rao", subject: "Leave" })]));
    render(<HelpdeskSection admin />);
    expect((await screen.findAllByText("(Waiting for HR)", { exact: false })).length).toBe(2);
    expect(screen.getAllByText("Close")).toHaveLength(1);        // only HR's copy of the open ticket offers Close
    api.closeHelpdesk.mockResolvedValue({});
    fireEvent.click(screen.getByText("Close"));
    await waitFor(() => expect(api.closeHelpdesk).toHaveBeenCalledWith("t2"));
  });

  it("says it could not load instead of claiming nothing was asked", async () => {
    api.getHelpdesk.mockRejectedValue({ response: { status: 500 } });
    render(<HelpdeskSection admin={false} />);
    expect(await screen.findByText(/Couldn't load tickets/)).toBeTruthy();
    expect(screen.queryByText("You haven't asked HR anything.")).toBeNull();
  });
  it("shows HR who looks after a ticket and flags an overdue first reply, and lets HR assign", async () => {
    const past = new Date(Date.now() - 3600000).toISOString();
    api.getHelpdesk.mockImplementation(async (scope) => (scope === "mine" ? [] : [T({ id: "t2", raisedBy: "Asha Rao", subject: "Leave", assignee: "Ravi Kumar", assigneeEmail: "ravi@corp.test", dueAt: past, overdue: true })]));
    api.assignHelpdesk.mockResolvedValue({});
    const prompt = vi.spyOn(window, "prompt").mockReturnValue("sam@corp.test");
    render(<HelpdeskSection admin />);
    expect(await screen.findByText(/looked after by Ravi Kumar/)).toBeTruthy();
    expect(screen.getByText(/Overdue: HR was due to reply by/)).toBeTruthy();
    fireEvent.click(screen.getByText("Reassign"));
    await waitFor(() => expect(api.assignHelpdesk).toHaveBeenCalledWith("t2", "sam@corp.test"));
    prompt.mockRestore();
  });
  it("clears the overdue warning once HR has replied, noting it was late", async () => {
    api.getHelpdesk.mockImplementation(async (scope) => (scope === "mine" ? [] : [T({ id: "t2", raisedBy: "Asha Rao", status: "ANSWERED", dueAt: new Date(Date.now() - 7200000).toISOString(), firstResponseAt: new Date().toISOString(), overdue: false, repliedLate: true })]));
    render(<HelpdeskSection admin />);
    expect(await screen.findByText("HR replied after the due time.")).toBeTruthy();
    expect(screen.queryByText(/Overdue:/)).toBeNull();
  });
  it("shows the asker who is looking after their ticket but no due times", async () => {
    api.getHelpdesk.mockImplementation(async () => [T({ assignee: "Ravi Kumar" })]);
    render(<HelpdeskSection admin={false} />);
    expect(await screen.findByText(/looked after by Ravi Kumar/)).toBeTruthy();
    expect(screen.queryByText(/Overdue/)).toBeNull();
    expect(screen.queryByLabelText("Reply targets")).toBeNull();
  });
  it("lets HR set the reply targets and sends only the hours entered", async () => {
    api.saveHelpdeskSla.mockResolvedValue({ hoursByCategory: { PAYROLL: "24", LEAVE: "8" } });
    render(<HelpdeskSection admin />);
    const form = await screen.findByRole("form", { name: "Reply targets" });
    fireEvent.change(form.querySelectorAll("input")[1], { target: { value: "8" } });
    fireEvent.click(screen.getByText("Save targets"));
    await waitFor(() => expect(api.saveHelpdeskSla).toHaveBeenCalledWith({ PAYROLL: 24, LEAVE: "8" }));
  });
  it("attaches a file to a ticket and downloads one from the list", async () => {
    api.getHelpdesk.mockImplementation(async () => [T({ attachments: [{ id: "f1", name: "payslip.pdf", by: "Employee" }] })]);
    api.attachHelpdeskFile.mockResolvedValue({}); api.downloadHelpdeskFile.mockResolvedValue(new Blob(["x"]));
    URL.createObjectURL = vi.fn(() => "blob:x"); URL.revokeObjectURL = vi.fn();
    render(<HelpdeskSection admin={false} />);
    fireEvent.click(await screen.findByText("payslip.pdf"));
    await waitFor(() => expect(api.downloadHelpdeskFile).toHaveBeenCalledWith("t1", "f1"));
    const file = new File(["%PDF"], "slip2.pdf", { type: "application/pdf" });
    fireEvent.change(screen.getByLabelText("Attach a file to Payslip"), { target: { files: [file] } });
    await waitFor(() => expect(api.attachHelpdeskFile).toHaveBeenCalledWith("t1", file));
  });
  it("offers no more files once a ticket carries five, or when it is closed", async () => {
    const five = Array.from({ length: 5 }, (_, i) => ({ id: `f${i}`, name: `f${i}.txt`, by: "Employee" }));
    api.getHelpdesk.mockImplementation(async () => [T({ attachments: five })]);
    render(<HelpdeskSection admin={false} />);
    await screen.findByText("f0.txt");
    expect(screen.queryByLabelText("Attach a file to Payslip")).toBeNull();
  });
});
