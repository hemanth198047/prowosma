import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getHelpdesk: vi.fn(), raiseHelpdesk: vi.fn(), replyHelpdesk: vi.fn(), closeHelpdesk: vi.fn() }));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import HelpdeskSection from "../../../pages/hr/HelpdeskSection";

const T = (o) => ({ id: "t1", category: "PAYROLL", subject: "Payslip", status: "OPEN", messages: [{ by: "Employee", text: "Short pay" }], ...o });

describe("HelpdeskSection", () => {
  beforeEach(() => { vi.clearAllMocks(); api.getHelpdesk.mockImplementation(async (scope) => (scope === "mine" ? [T()] : [])); });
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
});
