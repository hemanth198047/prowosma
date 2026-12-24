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
});
