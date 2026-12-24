import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getExitInterview: vi.fn(), saveExitInterview: vi.fn() }));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import ExitInterviewSection from "../../../pages/hr/ExitInterviewSection";

describe("ExitInterviewSection", () => {
  beforeEach(() => { vi.clearAllMocks(); api.getExitInterview.mockResolvedValue({}); });
  it("is hidden for non-HR and for people who are still employed", async () => {
    const a = render(<ExitInterviewSection employeeId="e1" admin={false} left />);
    expect(a.container.textContent).toBe("");
    const b = render(<ExitInterviewSection employeeId="e1" admin left={false} />);
    expect(b.container.textContent).toBe("");
    expect(api.getExitInterview).not.toHaveBeenCalled();
  });
  it("saves the answers HR typed", async () => {
    api.saveExitInterview.mockResolvedValue({});
    render(<ExitInterviewSection employeeId="e1" admin left />);
    fireEvent.change(await screen.findByLabelText("Interview date"), { target: { value: "2026-12-01" } });
    fireEvent.change(screen.getByLabelText("Main reason for leaving"), { target: { value: "BETTER_PAY" } });
    fireEvent.click(screen.getByText("Save exit interview"));
    await waitFor(() => expect(api.saveExitInterview).toHaveBeenCalledWith("e1", expect.objectContaining({ conductedOn: "2026-12-01", primaryReason: "BETTER_PAY", wouldRecommend: "YES" })));
  });

  it("will not offer a blank form when the recorded interview could not be loaded", async () => {
    api.getExitInterview.mockRejectedValue({ response: { status: 500 } });
    render(<ExitInterviewSection employeeId="e1" admin left />);
    expect(await screen.findByText(/can't be edited safely/)).toBeTruthy();
    expect(screen.queryByText("Save exit interview")).toBeNull();
    api.getExitInterview.mockResolvedValue({});
    fireEvent.click(screen.getByText("Retry"));
    expect(await screen.findByText("Save exit interview")).toBeTruthy();
  });
  it("clears the form when the next person has no interview", async () => {
    api.getExitInterview.mockImplementation(async (id) => (id === "a" ? { id: "x", conductedOn: "2026-11-01", primaryReason: "MANAGER", wouldRecommend: "NO", wouldReturn: "NO", whatWorked: "Pay", whatToImprove: "" } : {}));
    const { rerender } = render(<ExitInterviewSection employeeId="a" admin left />);
    await waitFor(() => expect(screen.getByLabelText("Main reason for leaving").value).toBe("MANAGER"));
    rerender(<ExitInterviewSection employeeId="b" admin left />);
    await waitFor(() => expect(screen.getByLabelText("Main reason for leaving").value).toBe("PERSONAL"));
    expect(screen.getByLabelText("What worked well").value).toBe("");
  });
});
