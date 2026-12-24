import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen } from "@testing-library/react";

const api = vi.hoisted(() => ({ getExitSummary: vi.fn() }));
vi.mock("../../../api/hr", () => api);
import ExitSummarySection from "../../../pages/hr/ExitSummarySection";

beforeEach(() => vi.clearAllMocks());

describe("Exit interview summary", () => {
  it("says how many more interviews are needed instead of showing figures", async () => {
    api.getExitSummary.mockResolvedValue({ interviews: 3, minimum: 5, hidden: true });
    render(<ExitSummarySection />);
    expect(await screen.findByText(/3 of the 5 exit interviews needed/)).toBeTruthy();
    expect(screen.queryByText("Main reason")).toBeNull();
  });
  it("shows counts and shares once enough interviews exist", async () => {
    api.getExitSummary.mockResolvedValue({ interviews: 5, minimum: 5, hidden: false, reasons: { BETTER_PAY: 3, MANAGER: 2 }, wouldRecommend: { YES: 4, NO: 1 }, wouldReturn: { MAYBE: 5 } });
    render(<ExitSummarySection />);
    expect(await screen.findByText("Better pay")).toBeTruthy();
    expect(screen.getByText("60%")).toBeTruthy();
    expect(screen.getByText("Would come back")).toBeTruthy();
  });
  it("is absent for people who may not see it and says so when loading fails", async () => {
    api.getExitSummary.mockRejectedValueOnce({ response: { status: 403 } });
    const { container, unmount } = render(<ExitSummarySection />);
    await new Promise((r) => setTimeout(r, 20));
    expect(container.textContent).toBe("");
    unmount();
    api.getExitSummary.mockRejectedValueOnce(new Error("down"));
    render(<ExitSummarySection />);
    expect(await screen.findByRole("alert")).toBeTruthy();
  });
});
