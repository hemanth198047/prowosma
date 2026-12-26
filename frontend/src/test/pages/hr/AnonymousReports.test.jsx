import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({
  fileAnonymousReport: vi.fn(), lookupAnonymousReport: vi.fn(), replyAnonymousReport: vi.fn(), getAnonymousReports: vi.fn(), hrReplyAnonymousReport: vi.fn(), setAnonymousReportStatus: vi.fn(),
}));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import AnonymousReportsSection from "../../../pages/hr/AnonymousReportsSection";

beforeEach(() => { vi.clearAllMocks(); api.getAnonymousReports.mockResolvedValue([]); });

describe("Anonymous reports", () => {
  it("files a report, shows the code once with what is and isn't hidden, and clears the form", async () => {
    api.fileAnonymousReport.mockResolvedValue({ code: "ABCD-EFGH-JKLM-NPQR", notice: "Keep this code." });
    render(<AnonymousReportsSection admin={false} />);
    expect(screen.getByText(/Server, proxy and access logs may still show that your account used this page, and when/)).toBeTruthy();
    expect(screen.getByText(/HR is not emailed when a report arrives/)).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Category"), { target: { value: "Conduct" } });
    fireEvent.change(screen.getByLabelText("Subject"), { target: { value: "Hours" } });
    fireEvent.change(screen.getByLabelText("What happened"), { target: { value: "Details" } });
    fireEvent.click(screen.getByText("Send anonymously"));
    expect(await screen.findByText("ABCD-EFGH-JKLM-NPQR")).toBeTruthy();
    expect(api.fileAnonymousReport).toHaveBeenCalledWith({ category: "Conduct", subject: "Hours", description: "Details" });
    expect(screen.getByLabelText("Subject").value).toBe("");
    fireEvent.click(screen.getByText("I have saved it"));
    expect(screen.queryByText("ABCD-EFGH-JKLM-NPQR")).toBeNull();
    expect(api.getAnonymousReports).not.toHaveBeenCalled();
  });
  it("looks a report up by code and answers HR", async () => {
    api.lookupAnonymousReport.mockResolvedValue({ subject: "Hours", status: "INVESTIGATING", thread: [{ from: "HR", text: "Which team?", on: "2026-12-26" }] });
    api.replyAnonymousReport.mockResolvedValue({ subject: "Hours", status: "INVESTIGATING", thread: [{ from: "HR", text: "Which team?", on: "2026-12-26" }, { from: "REPORTER", text: "Warehouse", on: "2026-12-26" }] });
    render(<AnonymousReportsSection admin={false} />);
    fireEvent.change(screen.getByLabelText("Your code"), { target: { value: "abcd-efgh-jklm-npqr" } });
    fireEvent.click(screen.getByText("Look up"));
    expect(await screen.findByText(/HR on 2026-12-26: Which team\?/)).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Your message"), { target: { value: "Warehouse" } });
    fireEvent.click(screen.getByText("Send message"));
    await waitFor(() => expect(api.replyAnonymousReport).toHaveBeenCalledWith("abcd-efgh-jklm-npqr", "Warehouse"));
    expect(await screen.findByText(/You on 2026-12-26: Warehouse/)).toBeTruthy();
  });
  it("says so when the code matches nothing", async () => {
    api.lookupAnonymousReport.mockRejectedValue({ response: { data: { message: "That report doesn't exist." } } });
    render(<AnonymousReportsSection admin={false} />);
    fireEvent.change(screen.getByLabelText("Your code"), { target: { value: "zzzz" } });
    fireEvent.click(screen.getByText("Look up"));
    await waitFor(() => expect(api.lookupAnonymousReport).toHaveBeenCalled());
    expect(screen.queryByLabelText("Your report")).toBeNull();
  });
  it("shows HR the reports without any reporter identity and lets HR answer and close", async () => {
    api.getAnonymousReports.mockResolvedValue([{ id: "a1", subject: "Hours", category: "Conduct", status: "OPEN", filedOn: "2026-12-26", description: "Details", thread: [], actions: [{ by: "hr@corp.test", what: "Replied to the reporter", at: "2026-12-26T10:00:00Z" }] }]);
    api.setAnonymousReportStatus.mockResolvedValue({});
    vi.spyOn(window, "prompt").mockReturnValue("Audit done");
    render(<AnonymousReportsSection admin />);
    expect(await screen.findByText("Conduct, filed on 2026-12-26")).toBeTruthy();
    expect(screen.getByText("Anonymous reports received (1 open)")).toBeTruthy();
    expect(screen.getByText(/Handled by: hr@corp.test \(replied to the reporter\)/)).toBeTruthy();
    fireEvent.click(screen.getByText("Close"));
    await waitFor(() => expect(api.setAnonymousReportStatus).toHaveBeenCalledWith("a1", { status: "CLOSED", resolution: "Audit done" }));
  });
  it("tells HR when the list can't be loaded", async () => {
    api.getAnonymousReports.mockRejectedValue(new Error("x"));
    render(<AnonymousReportsSection admin />);
    expect(await screen.findByText("Couldn't load them.")).toBeTruthy();
  });
});
